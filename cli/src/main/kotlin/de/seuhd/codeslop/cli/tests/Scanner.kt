package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.catalog.Catalog
import de.seuhd.codeslop.cli.catalog.Detection
import de.seuhd.codeslop.cli.catalog.Profile
import de.seuhd.codeslop.cli.check.ExemptionComment
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.util.BuildVersion
import de.seuhd.codeslop.cli.util.Glob
import de.seuhd.codeslop.cli.util.RepositoryPaths
import de.seuhd.codeslop.cli.util.UnsafePathException
import de.seuhd.codeslop.cli.util.hasGeneratedHeader
import de.seuhd.codeslop.cli.vendored.VendoredTexts
import java.nio.file.Files
import java.nio.file.Path

/**
 * Scans test files with the detectors of the profiles that apply to each file, then applies the exemptions and the
 * baseline. It splits the findings into errors, candidates, and, with `[tests] heuristics = "report"`, findings of
 * heuristic rules that it reports without failing the scan.
 */
class Scanner(
    private val root: Path,
    private val config: Config,
    private val catalog: Catalog = Catalog.bundled,
    profiles: List<Profile> = Profile.bundled,
    private val detectors: List<Detector> = Detectors.all,
    languages: List<LanguageAdapter> = Languages.all,
    /** The repository files relative to the root, or null for the tracked files and the new, not ignored files. */
    files: List<String>? = null
) {
    private val vendor by lazy { VendoredTexts.of(root, config, BuildVersion.CURRENT) }
    private val testFiles = TestFiles(root, config, languages)
    private val noTests =
        languages.map { it.names.first() }.let { names ->
            "The scan did not find a test file, so it did not check a test. It reads tests in " +
                names.dropLast(1).joinToString() + ", and " + names.last() + ". Add other files in these " +
                "languages with `[tests] include`."
        }
    private val exemptionComment = ExemptionComment.from(config, catalog.rules.map { it.id }.toSet())
    private val testRules =
        catalog.rules
            .filter { it.catalog == TESTS_CATALOG }
            .map { it.id }
            .toSet()
    private val conventionRules =
        catalog.rules
            .filter { it.catalog == TESTS_CATALOG && it.config.string(CONVENTION) != null }
            .map { it.id }
            .toSet()
    private val conventions = config.strings(Decisions.CONVENTIONS).orEmpty().toSet()
    private val context =
        ScanContext(root, config, testFiles, profiles, files, languages) { vendor?.isCopy(it) == true }
    private val support = SupportFiles(testFiles, context)

    /** The files that the scan reads, which `scan-tests --list` prints and the hooks use. */
    val files = ScanFiles(context, testFiles, support, languages)

    private val heuristics: String = config.string("tests.heuristics") ?: BASELINE

    /** The path of the baseline, relative to the root. */
    val baselinePath: String = Baseline.path(config)

    /** The baseline file. Throws [UnsafePathException] when [baselinePath] points outside the root. */
    fun baselineFile(): Path = RepositoryPaths.resolve(root, baselinePath, "[tests] baseline")

    /** The baseline at [file], with each file renamed since the last commit of the baseline under its new path. */
    fun baseline(file: Path = baselineFile()): Baseline {
        val baseline = Baseline.read(file)
        val vanished = baseline.counts.keys.any { !Files.exists(root.resolve(it.path)) }
        return if (vanished) baseline.renamed(Renames.ofBaseline(root, baselinePath)) else baseline
    }

    /**
     * Scans [paths], relative to the root, or all test files when [paths] is null, against [given] or, when [given] is
     * null, against the baseline file. If the root is not a directory or the baseline path points outside the root, the
     * scan reports a failure and uses an empty baseline.
     */
    fun scan(
        paths: List<String>?,
        given: Baseline? = null
    ): ScanResult {
        val findings = mutableListOf<ScanFinding>()
        val failures = mutableListOf<String>()
        val baseline = given ?: readBaseline(failures)
        val listed = files.tests(paths)
        val links = listed.filter(context::link)
        val scanned = mutableListOf<SourceFile>()
        for (path in listed - links.toSet()) {
            read(path, paths != null, failures)?.takeIf { !hasGeneratedHeader(it) }?.let {
                val file = context.sources.of(path, testFiles.languageOf(path)!!, it)
                scanned += file
                findings += scanFile(file)
            }
        }
        for (file in support.stubs(paths)) findings += scanFile(file, support = true)
        for (loaded in support.loaded(paths, scanned)) findings += scanFile(loaded.file, loaders = loaded.loaders)
        if (heuristics != BASELINE && heuristics != REPORT) {
            failures += "[tests] heuristics = \"$heuristics\" is neither \"$BASELINE\" nor \"$REPORT\"."
        }
        val (all, candidates) = findings.partition { it.severity == Severity.ERROR }
        val (reported, errors) = all.partition { reportsOnly(it.rule) }
        val groups = errors.groupBy { Baseline.Key(it.rule, it.path) }
        val (over, within) = groups.entries.partition { it.value.size > baseline.allowed(it.key) }
        val stale =
            if (paths == null) {
                baseline.counts
                    .filter { (key, allowed) ->
                        !reportsOnly(key.rule) && (groups[key]?.size ?: 0) < allowed
                    }.map { (key, allowed) ->
                        "$baselinePath: allows $allowed of ${key.rule} in ${key.path}, which has " +
                            "${groups[key]?.size ?: 0}. Run scan-tests --update-baseline."
                    }
            } else {
                emptyList()
            }
        val order = compareBy<ScanFinding>({ it.path }, { it.line }, { it.rule })
        val failing = over.flatMap { it.value }.sortedWith(order)
        val decisions = Decisions(root, config, testRules, context.data.unmatched(), conventionRules)
        val full = paths == null
        return ScanResult(
            failing,
            within.flatMap { it.value }.sortedWith(order),
            candidates,
            stale,
            failures,
            reported.sortedWith(order),
            buildList {
                addAll(ExemptionExample(config).lines(root, failing))
                addAll(listOfNotNull(DISK_NOTE.takeIf { full && context.fromDisk }))
                addAll(listOfNotNull(noTests.takeIf { full && listed.isEmpty() }))
                addAll(links.map { "$it has a symbolic link on its path, which the scan skips." })
                addAll(decisions.notes.takeIf { full }.orEmpty())
            },
            decisions.violations
        )
    }

    private fun read(
        path: String,
        named: Boolean,
        failures: MutableList<String>
    ): String? =
        context.read(path).also { text ->
            if (text == null && (named || context.exists(path))) failures += "$path: $UNREADABLE"
        }

    private fun reportsOnly(rule: String): Boolean =
        heuristics == REPORT && catalog[rule]?.detection == Detection.HEURISTIC

    private fun readBaseline(failures: MutableList<String>): Baseline =
        try {
            if (Files.isDirectory(root)) {
                baseline().also { failures += it.problems(baselinePath) }
            } else {
                failures += "$root: no such directory"
                Baseline(emptyMap())
            }
        } catch (e: UnsafePathException) {
            failures += e.message.orEmpty()
            Baseline(emptyMap())
        }

    /** The error counts per rule and file for [paths], or for the whole repository, without the baseline. */
    fun counts(paths: List<String>? = null): Map<Baseline.Key, Int> =
        scan(paths, Baseline(emptyMap())).errors.groupingBy { Baseline.Key(it.rule, it.path) }.eachCount()

    private fun scanFile(
        file: SourceFile,
        support: Boolean = false,
        loaders: List<SourceFile> = emptyList()
    ): List<ScanFinding> {
        val allowances = Allowances(file, exemptionComment, classBodies = false)
        val invalid =
            allowances.invalid.map {
                ScanFinding(
                    file.path,
                    it.line,
                    EXEMPTION_COMMENT,
                    Severity.ERROR,
                    it.message
                )
            }
        val reported = mutableMapOf<Triple<Int, String, Severity>, Detector>()
        val applies = { detector: Detector, files: List<SourceFile> ->
            detector.profile == Detector.ANY || files.any { context.applies(detector.profile, it) }
        }
        val active =
            detectors
                .filter { enabled(it.rule, file.path) }
                .filter {
                    when {
                        support -> it is SupportDetector && context.applies(it.profile, file, support = true)
                        loaders.isNotEmpty() -> it.rule !in STAND_INS && applies(it, loaders)
                        else -> applies(it, listOf(file))
                    }
                }
        val findings =
            active
                .flatMap { detector ->
                    detector
                        .detect(file, context)
                        .filter {
                            reported.getOrPut(Triple(it.line, detector.rule, detector.severity)) { detector } ==
                                detector
                        }.map { ScanFinding(file.path, it.line, detector.rule, detector.severity, it.message) }
                }.filter { !allowances.covers(it.rule, it.line) }
        val unused =
            allowances.unused(active.map { it.rule }.toSet()).map {
                ScanFinding(file.path, it.line, EXEMPTION_COMMENT, Severity.ERROR, it.message)
            }
        return buildList {
            addAll(invalid)
            addAll(unused)
            addAll(findings)
        }.distinct().sortedWith(compareBy({ it.line }, { it.rule }))
    }

    private fun enabled(
        rule: String,
        path: String
    ): Boolean {
        val ruleConfig = context.ruleConfig(rule)
        val excluded = ruleConfig.strings("exclude").orEmpty().any { Glob(it).matches(path) }
        val followed = rule !in conventionRules || rule in conventions
        return ruleConfig.bool("enabled") != false && !excluded && followed
    }

    companion object {
        /** The rule key of a finding about an exemption comment itself. */
        const val EXEMPTION_COMMENT = "exemption-comment"

        /** The failure of a test file that the scan cannot read, after its path and a colon. */
        const val UNREADABLE = "cannot read the file"

        private const val TESTS_CATALOG = "tests"
        private const val CONVENTION = "convention"

        private val STAND_INS = setOf("fixed-sleep", "uncontrolled-clock-or-locale")

        /**
         * The values of `[tests] heuristics`. With `baseline`, errors of heuristic rules such as
         * `repeats-production-text` fail the scan unless the baseline allows them. With `report`, the scan only
         * reports them.
         */
        const val BASELINE = "baseline"
        const val REPORT = "report"

        private const val DISK_NOTE =
            "The root is outside a Git working tree, or Git is missing, so the scan read the files on disk."
    }
}

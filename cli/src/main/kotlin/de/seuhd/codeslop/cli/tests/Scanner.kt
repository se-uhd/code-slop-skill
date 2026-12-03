package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.catalog.Catalog
import de.seuhd.codeslop.cli.catalog.Detection
import de.seuhd.codeslop.cli.catalog.Profile
import de.seuhd.codeslop.cli.check.ExemptionComment
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.util.Glob
import de.seuhd.codeslop.cli.util.RepositoryPaths
import de.seuhd.codeslop.cli.util.UnsafePathException
import java.nio.file.Files
import java.nio.file.Path

/**
 * Scans test files with the detectors of the profiles that apply to each file, and applies the exemptions and the
 * baseline. It splits the findings into errors, candidates, and, with `[tests] heuristics = "report"`, the findings of
 * the heuristic rules that it only reports.
 */
class Scanner(
    private val root: Path,
    private val config: Config,
    private val catalog: Catalog = Catalog.bundled,
    profiles: List<Profile> = Profile.bundled,
    private val detectors: List<Detector> = Detectors.all,
    private val languages: List<LanguageAdapter> = Languages.all,
    /** The files of the repository relative to the root, or null for those that Git tracks or would track. */
    files: List<String>? = null
) {
    private val testFiles = TestFiles(root, config, languages)
    private val noTests =
        languages.map { it.names.first() }.let { names ->
            "The scan found no test file, so it checked no test. It reads the tests of " +
                names.dropLast(1).joinToString() + ", and " + names.last() + ". `[tests] include` adds a file of " +
                "these languages."
        }
    private val exemptionComment = ExemptionComment.from(config, catalog.rules.map { it.id }.toSet())
    private val testRules =
        catalog.rules
            .filter { it.catalog == TESTS_CATALOG }
            .map { it.id }
            .toSet()
    private val context = ScanContext(root, config, testFiles, profiles, files, languages)
    private val support = SupportFiles(testFiles, context)

    private val heuristics: String = config.string("tests.heuristics") ?: BASELINE

    /** The path of the baseline, relative to the root. */
    val baselinePath: String = Baseline.path(config)

    /** The file of the baseline. Throws [UnsafePathException] when [baselinePath] leads out of the root. */
    fun baselineFile(): Path = RepositoryPaths.resolve(root, baselinePath, "[tests] baseline")

    /** The data files of the production code, whose values count as production text of the tests of a language. */
    fun dataFiles(): List<String> = languages.flatMap { context.data.of(context.production(it.id)) }.distinct().sorted()

    /** The test files among [paths], or all test files of the repository when [paths] is null. */
    fun testFiles(paths: List<String>?): List<String> = (paths ?: context.repositoryFiles).filter(testFiles::isTest)

    /**
     * The files among [paths] that the scanner reads with the rules of the tests: the test files, and the files that a
     * test loads, such as `tests/helper.bash`. Without [paths], those of the repository.
     */
    fun scannedFiles(paths: List<String>?): List<String> {
        val tests = testFiles(paths)
        val read =
            tests.filter { paths == null && !context.link(it) }.mapNotNull { path ->
                context.read(path)?.let { SourceFile(path, testFiles.languageOf(path)!!, it) }
            }
        return (tests + support.loaded(paths, read).map { it.file.path }).distinct()
    }

    /** The baseline at [file], with each file renamed since the baseline changed under its new path. */
    fun baseline(file: Path = baselineFile()): Baseline {
        val baseline = Baseline.read(file)
        val vanished = baseline.counts.keys.any { !Files.exists(root.resolve(it.path)) }
        return if (vanished) baseline.renamed(Renames.ofBaseline(root, baselinePath)) else baseline
    }

    /**
     * Scans [paths], relative to the root, or every test file of the repository when [paths] is null, against [given],
     * or against the file of the baseline when [given] is null. A root that is no directory or a baseline path out of
     * the root is then a failure, and the scan uses an empty baseline.
     */
    fun scan(
        paths: List<String>?,
        given: Baseline? = null
    ): ScanResult {
        val findings = mutableListOf<ScanFinding>()
        val failures = mutableListOf<String>()
        val baseline = given ?: readBaseline(failures)
        val listed = testFiles(paths)
        val links = listed.filter(context::link)
        val scanned = mutableListOf<SourceFile>()
        for (path in listed - links.toSet()) {
            read(path, paths != null, failures)?.takeIf { !generated(it) }?.let {
                val file = SourceFile(path, testFiles.languageOf(path)!!, it)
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
        val decisions = Decisions(root, config, testRules, context.data.unmatched())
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
                addAll(links.map { "$it is a symbolic link, which the scan skips." })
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
            if (text == null && (named || context.exists(path))) failures += "$path: cannot read the file"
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

    /** The current count of errors per rule and file, before the baseline, for [paths] or the whole repository. */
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
                    // ADR-005 a rule that the detectors of two profiles find on a line counts once there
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
        return ruleConfig.bool("enabled") != false && !excluded
    }

    companion object {
        /** The rule key of a finding about an exemption comment itself. */
        const val EXEMPTION_COMMENT = "exemption-comment"

        private const val TESTS_CATALOG = "tests"
        private val STAND_INS = setOf("fixed-sleep", "uncontrolled-clock-or-locale")

        /**
         * Whether [text] is generated: a comment line `Code generated ... DO NOT EDIT.` before the first line of code,
         * as Go marks a generated file, or `@generated` in a comment of the first lines. Nobody can fix it in the file.
         */
        fun generated(text: String): Boolean {
            val head = text.lineSequence().take(HEAD_LINES).toList()
            val header = head.takeWhile { it.isBlank() || COMMENT.containsMatchIn(it) }
            return header.any { GO_GENERATED.containsMatchIn(it) } ||
                head.any { COMMENT.containsMatchIn(it) && GENERATED.containsMatchIn(it) }
        }

        private const val HEAD_LINES = 10
        private val COMMENT = Regex("""^\s*(?://|#|/\*|\*)""")
        private val GO_GENERATED = Regex("""^\s*(?://|#)\s*Code generated .* DO NOT EDIT\.\s*$""")
        private val GENERATED = Regex("""(?<![\w@])@generated\b""")

        /**
         * The values of `[tests] heuristics`. The errors of a heuristic rule, such as `repeats-production-text`, count
         * with `baseline` and are only reported with `report`.
         */
        const val BASELINE = "baseline"
        const val REPORT = "report"

        private const val DISK_NOTE =
            "The root is outside a Git working tree, or Git is missing, so the scan read the files on disk."
    }
}

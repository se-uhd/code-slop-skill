package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.catalog.Catalog
import de.seuhd.codeslop.cli.catalog.Profile
import de.seuhd.codeslop.cli.check.Issue
import de.seuhd.codeslop.cli.check.SuppressionComment
import de.seuhd.codeslop.cli.check.row
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.shell.ShellTree
import de.seuhd.codeslop.cli.util.BuildVersion
import de.seuhd.codeslop.cli.util.Glob
import de.seuhd.codeslop.cli.util.RepositoryPaths
import de.seuhd.codeslop.cli.util.UnsafePathException
import de.seuhd.codeslop.cli.vendored.VendoredCopy
import java.nio.file.Files
import java.nio.file.Path

/**
 * Scans test files with the detectors of the profiles that apply to each file, then applies the suppression comments
 * and the baseline. It splits the findings into errors, warnings, and, with `[tests] heuristics = "report"`, findings
 * of heuristic rules that it reports without failing the scan. A root that is not a directory or a baseline path
 * outside the root is a failure, and the scan then uses an empty baseline.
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
    private val vendored by lazy { VendoredCopy.of(root, config, BuildVersion.CURRENT) }
    private val testFiles = TestFiles(root, config, languages)

    /** The note of a scan that does not find a test file, with the languages in which it reads tests. */
    val noTestFile: String by lazy {
        val names = languages.filter { it.testPatterns.isNotEmpty() }.map { it.names.first() }
        val read =
            if (names.size > 1) names.dropLast(1).joinToString() + ", and " + names.last() else names.singleOrNull()
        val advice =
            read?.let { " It reads tests in $it. Add other files in such a language with `[tests] include`." }
        row(NO_TEST_FILE, "The scan checked no test, because it did not find a test file.${advice.orEmpty()}")
    }
    private val suppressionComment = SuppressionComment.from(config, catalog.ids)
    private val testRules =
        catalog.all
            .filter { it.catalog == TESTS_CATALOG }
            .map { it.id }
            .toSet()
    private val context =
        ScanContext(root, config, testFiles, profiles, files, languages) { vendored?.isCopy(it) == true }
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
     * Scans [paths], or all test files when [paths] is null, against [given] or the baseline file. The notes show a
     * suppression comment only for the errors in the files that [advised] accepts.
     */
    fun scan(
        paths: List<String>?,
        given: Baseline? = null,
        advised: (String) -> Boolean = { true }
    ): ScanResult {
        val issues = mutableListOf<ScanIssue>()
        val failures = mutableListOf<String>()
        val baseline = given ?: readBaseline(failures)
        val listed = files.tests(paths)
        val links = listed.filter(context::link)
        val scanned = mutableListOf<SourceFile>()
        for (path in listed - links.toSet()) {
            read(path, paths != null, failures)?.let {
                val file = context.sources.of(path, testFiles.languageOf(path)!!, it)
                scanned += file
                issues += scanFile(file)
            }
        }
        val stubs = support.stubs(paths)
        for (file in stubs) issues += scanFile(file, support = true)
        val loaded = support.loaded(paths, scanned)
        for (file in loaded) issues += scanFile(file.file, loaders = file.loaders)
        val unparsed = UnreadShellFiles.unparsed(trees(listOf(scanned, stubs, loaded.map { it.file }).flatten()))
        val unread = UnreadShellFiles.failed(trees(context.sources.all + stubs))
        if (heuristics != BASELINE && heuristics != REPORT) {
            failures +=
                row(INVALID_SETTING, "[tests] heuristics = \"$heuristics\" is neither \"$BASELINE\" nor \"$REPORT\".")
        }
        val [all, candidates] = issues.partition { it.severity == Severity.ERROR }
        val [reported, errors] = all.partition { reportsOnly(it.rule) }
        val groups = errors.groupBy { Baseline.Key(it.rule, it.path) }
        val [over, within] = groups.entries.partition { it.value.size > baseline.allowed(it.key) }
        val stale = if (paths == null) stale(baseline, groups, unread.isEmpty()) else emptyList()
        val order = compareBy<ScanIssue>({ it.path }, { it.line }, { it.rule })
        val failing = over.flatMap { it.value }.sortedWith(order)
        val full = paths == null
        val unmatched = if (full) testFiles.unmatched(context.repositoryFiles) else emptyList()
        val decisions = Decisions(config, testRules, context.data.unmatched(), unmatched)
        val remarks =
            detectors.flatMap { detector ->
                detector.notes(scanned.asSequence().filter { enabled(detector.rule, it.path) }, context)
            }
        return ScanResult(
            failing,
            within.flatMap { it.value }.sortedWith(order),
            candidates,
            stale,
            failures,
            reported.sortedWith(order),
            buildList {
                addAll(SuppressionExample(config).lines(root, failing.filter { advised(it.path) }))
                addAll(listOfNotNull(row(OUTSIDE_GIT, DISK_NOTE).takeIf { full && context.fromDisk }))
                addAll(listOfNotNull(noTestFile.takeIf { full && listed.isEmpty() }))
                addAll((links + support.links(scanned)).map { row(SYMBOLIC_LINK, LINK_NOTE, it) })
                addAll(unparsed)
                addAll(remarks.takeIf { full }.orEmpty())
                addAll(decisions.notes.takeIf { full }.orEmpty())
            },
            decisions.issues,
            unread,
            listOf(listed, stubs, loaded).sumOf { it.size }
        )
    }

    private fun trees(files: List<SourceFile>): Map<String, ShellTree> =
        files.filter { it.language.id == SHELL }.associate { it.path to it.shellTree }

    // ADR-029 without [complete], the scan lacks the syntax tree of a shell file and can miss errors in shell files
    private fun stale(
        baseline: Baseline,
        groups: Map<Baseline.Key, List<ScanIssue>>,
        complete: Boolean
    ): List<Issue> =
        baseline.counts
            .filter { [key, allowed] -> !reportsOnly(key.rule) && (groups[key]?.size ?: 0) < allowed }
            .filterKeys { complete || Languages.of(root, it.path)?.id != SHELL }
            .map { [key, allowed] ->
                val found = groups[key]?.size ?: 0
                val message =
                    "allows $allowed of ${key.rule} in ${key.path}, which has $found. Run code-slop update-baseline."
                Issue(baselinePath, null, message, kind = STALE_ENTRY)
            }

    private fun read(
        path: String,
        named: Boolean,
        failures: MutableList<String>
    ): String? =
        context.read(path).also { text ->
            if (text == null && (named || context.exists(path))) {
                failures += row(UNREADABLE, "cannot read the file", path)
            }
        }

    private fun reportsOnly(rule: String): Boolean = heuristics == REPORT && catalog.baseline(rule)

    private fun readBaseline(failures: MutableList<String>): Baseline =
        try {
            if (Files.isDirectory(root)) {
                baseline(baselineFile()).also { failures += it.problems(baselinePath) }
            } else {
                failures += row(INVALID_ROOT, "no such directory", root.toString())
                Baseline(emptyMap())
            }
        } catch (e: UnsafePathException) {
            failures += row(UNSAFE_PATH, e.message)
            Baseline(emptyMap())
        }

    /**
     * The error counts per rule and file for [paths], or for the whole repository, without the baseline, and the
     * failures of the scan, such as a test file that it cannot read or a missing shfmt.
     */
    fun counts(paths: List<String>? = null): Counts {
        val result = scan(paths, Baseline(emptyMap()))
        val errors = result.errors.groupingBy { Baseline.Key(it.rule, it.path) }.eachCount()
        return Counts(errors, result.failures + result.unread)
    }

    /** The [errors] of a scan per rule and file, and its [failures], after which the counts are incomplete. */
    data class Counts(
        val errors: Map<Baseline.Key, Int>,
        val failures: List<String>
    )

    private fun scanFile(
        file: SourceFile,
        support: Boolean = false,
        loaders: List<SourceFile> = emptyList()
    ): List<ScanIssue> {
        if (file.language.id == SHELL && file.shellTree.failure != null) return emptyList()
        val suppressions = Suppressions(file, suppressionComment, classBodies = false)
        val invalid =
            suppressions.invalid.map {
                ScanIssue(file.path, it.line, SUPPRESSION_COMMENT, Severity.ERROR, it.message, it.kind)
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
                        loaders.isNotEmpty() -> !it.standIn && applies(it, loaders)
                        else -> applies(it, listOf(file))
                    }
                }
        val issues =
            active
                .flatMap { detector ->
                    detector
                        .detect(file, context)
                        .filter {
                            reported.getOrPut(Triple(it.line, detector.rule, detector.severity)) { detector } ==
                                detector
                        }.map { ScanIssue(file.path, it.line, detector.rule, detector.severity, it.message) }
                }.filter { !suppressions.covers(it.rule, it.line) }
        val unused =
            suppressions.unused(active.map { it.rule }.toSet()).map {
                ScanIssue(file.path, it.line, SUPPRESSION_COMMENT, Severity.ERROR, it.message, it.kind)
            }
        return buildList {
            addAll(invalid)
            addAll(unused)
            addAll(issues)
        }.distinct().sortedWith(compareBy({ it.line }, { it.rule }))
    }

    private fun enabled(
        rule: String,
        path: String
    ): Boolean {
        val ruleConfig = context.ruleConfig(rule)
        val excluded = ruleConfig.strings("exclude").orEmpty().any { Glob(it).matches(path) }
        return context.switches.enabled(rule) && !excluded
    }

    companion object {
        /** The rule ID of a finding about a suppression comment itself, which the baseline counts under this ID. */
        const val SUPPRESSION_COMMENT = "suppression-comment"

        /** The kind of the row of a test file that the scan cannot read. */
        const val UNREADABLE = "unreadable-test-file"

        /** The kind of the row of a value of the configuration that the scan refuses. */
        const val INVALID_SETTING = "invalid-setting"
        private const val STALE_ENTRY = "stale-baseline-entry"
        private const val OUTSIDE_GIT = "files-read-outside-git"
        private const val NO_TEST_FILE = "no-test-file"
        private const val SYMBOLIC_LINK = "skipped-symbolic-link"
        private const val INVALID_ROOT = "invalid-root"
        private const val SHELL = "shell"
        private const val UNSAFE_PATH = "unsafe-path"

        private const val TESTS_CATALOG = "tests"

        /**
         * The values of `[tests] heuristics`. With `baseline`, errors of heuristic rules such as
         * `fragile-test` fail the scan unless the baseline allows them. With `report`, the scan only
         * reports them.
         */
        const val BASELINE = "baseline"
        const val REPORT = "report"

        private const val LINK_NOTE = "has a symbolic link on its path, which the scan skips."
        private const val DISK_NOTE =
            "The scan read the files on disk, because the root is outside a Git working tree, or Git is missing."
    }
}

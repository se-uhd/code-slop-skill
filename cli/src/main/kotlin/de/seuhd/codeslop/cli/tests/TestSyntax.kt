package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.catalog.Profile
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.util.Glob

/**
 * Counts what the `[diff]` tables of its profiles name in a test file, for [Weakening]. A support file among
 * [testFiles] uses the tables of those of the [profiles] that apply to it in the scan of [context].
 */
class TestSyntax(
    private val context: ScanContext,
    private val testFiles: TestFiles,
    private val profiles: List<Profile>
) {
    // ADR-034 the detectors of the scan decide whether a skip gives a reason
    private val skipDetectors = Detectors.all.filterIsInstance<SkipDetector>()

    /** The assertions of [file] in the syntax of the profiles [applying], with those of the [functions] it calls. */
    fun assertions(
        applying: List<Profile>,
        file: SourceFile,
        functions: TestFunctions
    ): Int {
        val pattern = union(applying.flatMap { it.diff.assertions }) ?: return 0
        return functions.count(file) { source ->
            val syntax = if (source === file) pattern else support(source)
            syntax
                ?.findAll(source.code)
                ?.map { it.range.first }
                ?.toList()
                .orEmpty()
        }
    }

    /** The skips of [file] in the syntax of the profiles [applying] whose reason no [SkipDetector] accepts. */
    fun skips(
        applying: List<Profile>,
        file: SourceFile
    ): Int {
        val found = union(applying.flatMap { it.diff.skips })?.findAll(file.code)?.toList().orEmpty()
        if (found.isEmpty()) return 0
        val ids = applying.map { it.id }.toSet()
        val reasoned = skipDetectors.filter { it.profile in ids }.flatMap { it.reasoned(file) }
        return found.count { skip -> reasoned.none { it in skip.range } }
    }

    /** The matches in [file] of the back doors that the profiles [applying] name for a system test at its path. */
    fun backDoors(
        applying: List<Profile>,
        file: SourceFile
    ): Int {
        val tables =
            applying.map { it.diff.backDoors }.filter { it.files.any { glob -> Glob(glob).matches(file.path) } }
        return union(tables.flatMap { it.syntax })?.findAll(file.code)?.count() ?: 0
    }

    private fun support(file: SourceFile): Regex? =
        union(
            profiles
                .filter { context.applies(it.id, file, support = !testFiles.isTest(file.path)) }
                .flatMap { it.diff.assertions }
        )

    private fun union(patterns: List<Regex>): Regex? =
        patterns
            .map { it.pattern }
            .distinct()
            .takeIf { it.isNotEmpty() }
            ?.let { alternatives -> Regex(alternatives.joinToString("|") { "(?:$it)" }, RegexOption.MULTILINE) }
}

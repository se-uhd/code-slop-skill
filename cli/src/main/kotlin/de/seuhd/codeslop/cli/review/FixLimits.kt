package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.tests.TestFiles

/**
 * The limits of short reviews and verification passes (ADR 016). A short review must cover fewer than
 * `[review] short-lines` changed lines over its chain since the last full review, in whatever order the records were
 * written. A verification pass may change only tests, test data, and the production files that an open finding names,
 * and at most `[review] verify-lines` lines since the last full review. A fix may also change the changelog and the
 * files in `docs/`, and their lines do not count.
 */
class FixLimits(
    private val trees: Trees,
    private val store: RecordStore,
    private val limits: ReviewConfig,
    private val changed: (String, String) -> Map<String, Int> = trees.diffs::changedLines
) {
    /** The violation of a short review from the tree [base] with [lines] changed lines, or none. */
    fun short(
        base: String,
        lines: Int
    ): List<Violation> {
        val total = lines + since(base, store.all().first)
        val message =
            "The change has $total changed lines since the last full review, and a short review covers fewer than " +
                "[review] short-lines = ${limits.shortLines}. Run a full review."
        return listOfNotNull(Violation(KIND, null, message).takeIf { total >= limits.shortLines })
    }

    /** Whether the short review [record] stays below `[review] short-lines` over its chain of [records]. */
    fun withinShort(
        record: ReviewRecord,
        records: List<ReviewRecord>
    ): Boolean = record.lines + since(record.base.tree, records) < limits.shortLines

    /**
     * The changed lines of the short reviews and verification passes in [records] that lead to [tree] since the last
     * full review, counted on the path with the most lines.
     */
    fun since(
        tree: String,
        records: List<ReviewRecord>
    ): Int = since(tree, records.groupBy { it.head.tree }, mutableMapOf(), emptySet())

    private fun since(
        tree: String,
        ending: Map<String, List<ReviewRecord>>,
        known: MutableMap<String, Int>,
        path: Set<String>
    ): Int {
        val before = ending[tree].orEmpty()
        return if (tree in path || before.isEmpty() || before.any { it.kind == ReviewRecord.FULL }) {
            0
        } else {
            known.getOrPut(tree) { before.maxOf { it.lines + since(it.base.tree, ending, known, path + tree) } }
        }
    }

    /** The violations of a verification pass after [previous] up to the tree [head]. */
    fun verify(
        previous: ReviewRecord,
        head: String
    ): List<Violation> {
        val chain =
            generateSequence(previous) { record ->
                record.previous?.let {
                    (store.read(it) as? RecordStore.Valid)?.record
                }
            }.toList()
        val start = chain.firstOrNull { it.kind == ReviewRecord.FULL } ?: chain.last()
        val testFiles = TestFiles(trees.root, Config.committed(trees.root))
        val named =
            previous.findings
                .filter { it.blocks }
                .flatMap { finding -> finding.places.map { it.path } }
                .toSet()
        val unnamed =
            changed(previous.head.tree, head).keys.filterNot {
                document(it) || it in named ||
                    test(it, testFiles)
            }
        val total = changed(start.head.tree, head).filterKeys { !document(it) }.values.sum()
        val files =
            "The fix changes ${unnamed.sorted().joinToString()}, which no open finding names. Run a full review."
        val lines =
            "The fixes since the review ${start.id} change $total lines of tests and production files, more than " +
                "[review] verify-lines = ${limits.verifyLines}. Run a full review."
        return listOfNotNull(
            Violation(KIND, null, files).takeIf { unnamed.isNotEmpty() },
            Violation(KIND, null, lines).takeIf { total > limits.verifyLines }
        )
    }

    private fun document(path: String): Boolean =
        path.startsWith(DOCUMENTS) || path.substringAfterLast('/').lowercase().startsWith(CHANGELOG)

    private fun test(
        path: String,
        testFiles: TestFiles
    ): Boolean = testFiles.isTest(path) || path.split('/').dropLast(1).any { it in TEST_DIRECTORIES }

    private companion object {
        const val KIND = "--kind"
        const val DOCUMENTS = "docs/"
        const val CHANGELOG = "changelog"
        private val TEST_DIRECTORIES =
            setOf("test", "tests", "__tests__", "__mocks__", "__fixtures__", "fixtures", "testdata", "e2e")
    }
}

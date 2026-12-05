package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.tests.TestFiles

/**
 * The limits of the cheap reviews (ADR 016): A short review covers fewer than `[review] short-lines` changed lines over
 * its chain since the last full review, in whatever order the records were written. A verification pass changes only
 * the production files that a finding of the chain names, by at most `[review] verify-lines` lines since the last full
 * review. The tests and the test data of a named file, the changelog, and the files in `docs/` count as part of a fix.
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
     * The changed lines of the short reviews and verification passes of [records] that lead to [tree] since the last
     * full review, on the path with the most lines.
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
        val named = previous.findings.flatMap { finding -> finding.places.map { it.path } }.toSet()
        val stems = named.map(::stem).filter { it.length >= MIN_STEM }
        val changed = changed(start.head.tree, head).filterKeys { production(it, stems, testFiles) }
        val unnamed = changed.keys - named
        val total = changed.values.sum()
        val files = "The fix changes ${unnamed.sorted().joinToString()}, which no finding names. Run a full review."
        val lines =
            "The fixes since the review ${start.id} change $total lines of production files, more than " +
                "[review] verify-lines = ${limits.verifyLines}. Run a full review."
        return listOfNotNull(
            Violation(KIND, null, files).takeIf { unnamed.isNotEmpty() },
            Violation(KIND, null, lines).takeIf { total > limits.verifyLines }
        )
    }

    private fun production(
        path: String,
        stems: List<String>,
        testFiles: TestFiles
    ): Boolean {
        val document = path.startsWith(DOCUMENTS) || path.substringAfterLast('/').lowercase().startsWith(CHANGELOG)
        val test = testFiles.isTest(path) || path.split('/').dropLast(1).any { it in TEST_DIRECTORIES }
        val named = path.split('/').map(::stem).any { segment -> stems.any { it in segment } }
        return !document && !(test && named)
    }

    private fun stem(path: String): String =
        path
            .substringAfterLast('/')
            .substringBefore('.')
            .lowercase()
            .filter { it.isLetterOrDigit() }

    private companion object {
        const val KIND = "--kind"
        const val DOCUMENTS = "docs/"
        const val CHANGELOG = "changelog"
        const val MIN_STEM = 3
        private val TEST_DIRECTORIES =
            setOf("test", "tests", "__tests__", "__mocks__", "__fixtures__", "fixtures", "testdata", "e2e")
    }
}

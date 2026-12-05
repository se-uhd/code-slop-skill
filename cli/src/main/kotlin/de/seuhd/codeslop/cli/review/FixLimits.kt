package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.tests.TestFiles

/**
 * The limits of the cheap reviews (ADR 016): A short review covers fewer than `[review] short-lines` changed lines over
 * its chain since the last full review. A verification pass changes only the production files that a finding of the
 * chain names, by at most `[review] verify-lines` lines since the last full review. The tests, the test data, the
 * changelog, and the documents count as part of a fix.
 */
class FixLimits(
    private val trees: Trees,
    private val store: RecordStore,
    private val limits: ReviewConfig
) {
    /** The violation of a short review from the tree [base] with [lines] changed lines, or none. */
    fun short(
        base: String,
        lines: Int
    ): List<Violation> {
        val records = store.all().first
        var total = lines
        var tree = base
        var prior = records.filter { it.head.tree == tree }.maxByOrNull { it.time }
        while (prior != null && prior.kind != ReviewRecord.FULL) {
            val time = prior.time
            total += prior.lines
            tree = prior.base.tree
            prior = records.filter { it.head.tree == tree && it.time < time }.maxByOrNull { it.time }
        }
        val message =
            "The change has $total changed lines since the last full review, and a short review covers fewer than " +
                "[review] short-lines = ${limits.shortLines}. Run a full review."
        return listOfNotNull(Violation(KIND, null, message).takeIf { total >= limits.shortLines })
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
        val changed = trees.diffs.changedLines(start.head.tree, head).filterKeys { production(it, testFiles) }
        val unnamed = changed.keys - previous.findings.flatMap { finding -> finding.places.map { it.path } }.toSet()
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
        testFiles: TestFiles
    ): Boolean {
        val name = path.substringAfterLast('/')
        val document =
            name.endsWith(".md") || path.startsWith("docs/") || path.startsWith("doc/") || name.startsWith("CHANGELOG")
        val testData = path.split('/').dropLast(1).any { it in TEST_DIRECTORIES }
        return !document && !testData && !testFiles.isTest(path)
    }

    private companion object {
        const val KIND = "--kind"
        private val TEST_DIRECTORIES =
            setOf("test", "tests", "__tests__", "__mocks__", "__fixtures__", "fixtures", "testdata", "e2e")
    }
}

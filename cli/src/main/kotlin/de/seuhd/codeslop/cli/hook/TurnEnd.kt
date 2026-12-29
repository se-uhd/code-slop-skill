package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.catalog.Catalog
import de.seuhd.codeslop.cli.check.Check
import de.seuhd.codeslop.cli.check.Issue
import de.seuhd.codeslop.cli.check.row
import de.seuhd.codeslop.cli.config.ConfigException
import de.seuhd.codeslop.cli.tests.TestScanCheck
import de.seuhd.codeslop.cli.util.sha256
import java.nio.file.Path

/**
 * The end of a turn in the worktrees of one repository at [roots], for `record-changed-files` and
 * `check-changed-files`. With a session, a call blocks only for the files that changed in it ([ChangedFiles]), and
 * again only when a finding of its last block is gone and no finding is new (ADR 003). The findings of all worktrees
 * count together.
 */
class TurnEnd(
    private val roots: List<Path>,
    private val tests: Check = TestScanCheck()
) {
    /** The outcome of the checks in each of the [worktrees] by its root, and whether the call blocks ([blocks]). */
    data class Outcome(
        val worktrees: Map<Path, ChangedFiles.Outcome>,
        val blocks: Boolean
    )

    /** Keeps the state of the changed files at the start of the session [sessionId], and returns the failures. */
    fun record(sessionId: String): List<String> {
        val starts = roots.associateWith { contained(it, { row -> null to listOf(row) }) { ChangedFiles(it).start() } }
        session(sessionId).update { record ->
            val new = starts.mapNotNull { [root, it] -> it.first?.let { start -> "$root" to start } }
            // ADR-016 the changes of the agent before a second call belong to the session, so the first record stays
            record.copy(start = new.toMap() + record.start)
        }
        return starts.values.flatMap { it.second }
    }

    /** The outcome of a call with the state of the session [sessionId], or of a call without a state. */
    fun check(sessionId: String?): Outcome {
        val session = sessionId?.let(::session)
        val start = session?.load()?.start.orEmpty()
        val found =
            roots.associateWith {
                contained(it, { row -> ChangedFiles.Outcome(failures = listOf(row)) }) {
                    ChangedFiles(it, tests).check(start["$it"])
                }
            }
        var outcome = Outcome(found, found.values.any { it.issues.isNotEmpty() })
        session?.update { record ->
            val worktrees = found.mapValues { asked(it.value, record.named) }
            // ADR-003 the comparison with the last block leaves the line of a finding out
            val digests =
                worktrees.flatMap { [root, it] ->
                    it.issues.map { issue -> sha256("$root ${issue.copy(line = null)}") }
                }
            val blocks = digests.isNotEmpty() && (record.blocked.isEmpty() || fewer(digests, record.blocked))
            outcome = Outcome(worktrees, blocks)
            if (blocks) {
                record
                    .copy(blocked = digests, named = (record.named + found.values.flatMap { it.documents }).distinct())
            } else {
                record.copy(blocked = emptyList())
            }
        }
        return outcome
    }

    // ADR-017 the result of [action], or that of [failed] with a row for a wrong setting in the worktree at [root], so
    // that the other worktrees are still checked
    private fun <T> contained(
        root: Path,
        failed: (String) -> T,
        action: () -> T
    ): T =
        try {
            action()
        } catch (e: ConfigException) {
            failed(row(e.kind, e.message, "$root"))
        }

    private fun session(id: String): Session =
        Session(Session.stateDir(Worktrees(roots.first()).commonDir(roots.first())), id)

    // ADR-014 a question about each new Markdown file that no block has named, and the advice for them
    private fun asked(
        outcome: ChangedFiles.Outcome,
        named: List<String>
    ): ChangedFiles.Outcome {
        val questions = (outcome.documents - named.toSet()).map { Issue(it, null, QUESTION, kind = NEW_MARKDOWN_FILE) }
        val advice = listOfNotNull(row(ADVICE, FIX).takeIf { questions.isNotEmpty() })
        return outcome.copy(issues = outcome.issues + questions, notes = outcome.notes + advice)
    }

    // ADR-003 whether no hash occurs more often in [digests] than in [last] and at least one occurs less often
    private fun fewer(
        digests: List<String>,
        last: List<String>
    ): Boolean {
        val allowed = last.groupingBy { it }.eachCount()
        val counts = digests.groupingBy { it }.eachCount()
        return digests.size < last.size && counts.all { [digest, count] -> count <= (allowed[digest] ?: 0) }
    }

    companion object {
        /** The rule ID of the variation whose fix the question quotes, so that a change of it reaches the question. */
        const val RULE = "timeless-documentation"

        private const val NEW_MARKDOWN_FILE = "new-markdown-file"
        private const val ADVICE = "advice"
        private const val RECORDS = "Delete a record of past events once its facts are where a reader needs them"

        private const val QUESTION =
            "is a new Markdown file. Check whether it records past events of the repository, such as test runs " +
                "or the findings of past reviews."

        private val FIX: String by lazy {
            val fix =
                checkNotNull(
                    Catalog.bundled
                        .variationsOfRule(RULE)
                        .singleOrNull { it.title == RECORDS }
                        ?.config
                        ?.string("fix")
                ) { "The rule sets lack the fix of $RULE for a record." }
            "Keep a new Markdown file that the user asked for. Run the skill review-documents on any other " +
                "such file, or apply the fix of $RULE for a record to it: ${fix.trim()} For each file that you " +
                "keep, say in one line what it is."
        }
    }
}

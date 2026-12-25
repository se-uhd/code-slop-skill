package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.catalog.Catalog
import de.seuhd.codeslop.cli.check.Check
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.CheckTarget
import de.seuhd.codeslop.cli.check.Issue
import de.seuhd.codeslop.cli.check.row
import de.seuhd.codeslop.cli.checks.markdown.MarkdownFiles
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.tests.BaselineGuard
import de.seuhd.codeslop.cli.tests.Scanner
import de.seuhd.codeslop.cli.tests.SuppressionExample
import de.seuhd.codeslop.cli.tests.TestScanCheck
import de.seuhd.codeslop.cli.util.Git
import de.seuhd.codeslop.cli.util.sha256
import java.nio.file.Path

/**
 * The command `check-changed-files` at the end of a turn checks the files of the worktree [root] that differ from HEAD
 * and the untracked files that Git does not ignore, with the configuration of HEAD. It scans the test files (ADR 016)
 * and compares them and the baseline with HEAD (ADR 008). With `[hook] stop-texts`, it checks the text of each file,
 * and with `[hook] review-documents`, it names each new Markdown file once per session (ADR 014). With a session, it
 * blocks again only when the findings are a strict subset of those of its last block (ADR 003).
 */
class ChangedFiles(
    private val root: Path,
    private val tests: Check = TestScanCheck()
) {
    private val worktrees = Worktrees(root)

    /** The [issues] and the [notes] of a call, and whether the call blocks the end of the turn ([blocks]). */
    data class Outcome(
        val issues: List<Issue>,
        val notes: List<String>,
        val blocks: Boolean
    )

    /** The outcome of a call with the state of the session [sessionId], or of a call without a state. */
    fun check(sessionId: String?): Outcome {
        val config = ReviewRequirement.config(root)
        val untracked = Git.paths(root, "ls-files", "-z", "--others", "--exclude-standard").orEmpty()
        val tracked = Git.paths(root, "diff", "--name-only", "-z", "--no-renames", "HEAD").orEmpty()
        val existing = worktrees.relative(root, (tracked + untracked).map(root::resolve))
        val result = if (config.hookEnabled("stop")) checks(config, existing).blocking() else CheckResult()
        val notes = listOf(result.notes, GitHooks.notes(root, config), uncommitted()).flatten()
        val session = sessionId?.let { Session(Session.stateDir(worktrees.commonDir(root)), it) }
        if (session == null) return Outcome(result.issues, notes, result.issues.isNotEmpty())
        val asking = config.bool("hook.$DOCUMENTS") == true
        val created = if (asking) untracked.filter { it in existing && MarkdownFiles.markdown(it) } else emptyList()
        var outcome = Outcome(emptyList(), notes, false)
        session.update { record ->
            val asked = (created - record.named.toSet()).map(::question)
            val issues = result.issues + asked
            val digests = issues.map { sha256(it.toString()) }.toSet()
            val last = record.blocked?.toSet()
            // ADR-003 a first block, and then a block only while the findings fall to a strict subset of the last ones
            val blocks = digests.isNotEmpty() && (last == null || (digests != last && last.containsAll(digests)))
            val advice = listOfNotNull(row(ADVICE, FIX).takeIf { asked.isNotEmpty() })
            outcome = Outcome(issues, notes + advice, blocks)
            val named = if (blocks) record.named + asked.map { it.path } else record.named
            record.copy(blocked = digests.toList().takeIf { blocks }, named = named)
        }
        return outcome
    }

    private fun checks(
        config: Config,
        existing: List<String>
    ): CheckResult {
        val on = config.hookEnabled("tests")
        val tested = if (on) Scanner(root, config).files.scanned(existing) else emptyList()
        val scan =
            if (tested.isEmpty()) {
                CheckResult()
            } else {
                tests.runSafely(root, config, CheckTarget.Files(tested.map(Path::of)))
            }
        // ADR-008 the baseline of the working tree against HEAD, also without a changed file, since a shell command can
        // raise the baseline
        val base = if (on) BaselineGuard(root, config).at("HEAD") else null
        val weakened = if (on) weakening(root, config, "HEAD", existing) else CheckResult()
        val guard = if (on) guarded(root, config, base, "HEAD") else CheckResult()
        val stopTexts = config.bool("hook.stop-texts") == true
        val texts = if (stopTexts) textChecks(root, config, existing) else CheckResult()
        val found = scan + weakened + guard + texts
        val directive = SuppressionExample(config).directive()
        val advice = "Fix each finding as described in its message, or allow a justified finding with `$directive`."
        // ADR-005 a suppression comment covers a finding of a rule of the scan or of check-comments, but no finding of
        // the comparison with HEAD, of the baseline guard, of a Markdown file, of the configuration, or of a
        // suppression comment, and no failure to compare a file
        return if (found.issues.none(Issue::suppressible)) {
            found
        } else {
            found + CheckResult(notes = listOf(row(ADVICE, advice)))
        }
    }

    private fun uncommitted(): List<String> =
        listOfNotNull(
            Config.uncommitted(root)?.let {
                row(
                    CHANGED_CONFIGURATION,
                    "differs from the configuration of HEAD, which check-changed-files reads.",
                    it
                )
            }
        )

    private fun question(path: String): Issue = Issue(path, null, QUESTION, kind = NEW_MARKDOWN_FILE)

    companion object {
        /** The key of `[hook]` that turns the question about new Markdown files on. */
        const val DOCUMENTS = "review-documents"

        /** The rule ID of the variation whose fix the question quotes, so that a change of it reaches the question. */
        const val RULE = "timeless-documentation"

        private const val NEW_MARKDOWN_FILE = "new-markdown-file"
        private const val CHANGED_CONFIGURATION = "changed-configuration-file"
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

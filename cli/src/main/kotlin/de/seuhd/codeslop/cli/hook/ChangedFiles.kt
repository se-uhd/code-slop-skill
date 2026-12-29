package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.check.Check
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.CheckTarget
import de.seuhd.codeslop.cli.check.Issue
import de.seuhd.codeslop.cli.check.row
import de.seuhd.codeslop.cli.checks.markdown.MarkdownFiles
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.tests.Scanner
import de.seuhd.codeslop.cli.tests.SuppressionExample
import de.seuhd.codeslop.cli.tests.TestScanCheck
import de.seuhd.codeslop.cli.tests.Weakening
import de.seuhd.codeslop.cli.util.GitTree
import java.nio.file.Path

/**
 * The checks of `check-changed-files` in the worktree [root] ([TurnEnd]): the files that differ from HEAD and the
 * untracked files that Git does not ignore, with the configuration of HEAD. They scan the test files (ADR 016) and
 * compare them with the start of the session, and the baseline with HEAD (ADR 008, ADR 034). `[hook] stop-texts` adds
 * the text checks, and `[hook] review-documents` a question about each new Markdown file (ADR 014).
 */
class ChangedFiles(
    private val root: Path,
    private val tests: Check = TestScanCheck()
) {
    private val worktrees = Worktrees(root)

    /**
     * The [issues] in the files that changed in the session and the findings in the [others], the [notes], the rows for
     * what Git could not list or read ([failures]), and the new Markdown files of the session ([documents]).
     */
    data class Outcome(
        val issues: List<Issue> = emptyList(),
        val notes: List<String> = emptyList(),
        val failures: List<String> = emptyList(),
        val others: List<Issue> = emptyList(),
        val documents: List<String> = emptyList()
    )

    /** The state of the changed files at the start of a session, and the failures of the calls of Git. */
    fun start(): Pair<Session.Start, List<String>> {
        val changed = ChangedPaths(root, worktrees)
        val weakening = Weakening(root, ReviewRequirement.config(root), GitTree(root, HEAD))
        return changed.start(weakening::compares) to changed.failures
    }

    /** The outcome of a call in a session that began with the state [started], or without such a state. */
    fun check(started: Session.Start?): Outcome {
        val config = ReviewRequirement.config(root)
        val changed = ChangedPaths(root, worktrees)
        val start = StartState(root, started, changed.all)
        val stop = config.hookEnabled("stop")
        val compared = stop && config.hookEnabled("tests")
        val result = if (stop) checks(config, changed, start).blocking() else CheckResult()
        val weakened = if (compared) weakened(config, changed, start).blocking().issues else emptyList()
        val [own, left] = (result.issues + weakened).partition { start.changed(it.path) }
        val known = weakened.map { it.path to it.kind }
        val earlier = if (compared) earlier(config, changed, start) else emptyList()
        val others = left + earlier.filter { (it.path to it.kind) !in known }
        val notes =
            listOf(result.notes, Weakening.advice(own), GitHooks.notes(root, config), uncommitted()).flatten()
        val documents = if (config.bool("hook.$DOCUMENTS") == true) created(changed, start) else emptyList()
        return Outcome(own, notes, unusable(root, config) + changed.failures, others, documents)
    }

    private fun created(
        changed: ChangedPaths,
        start: StartState
    ): List<String> =
        changed.untracked.filter { it in changed.existing && MarkdownFiles.markdown(it) && start.changed(it) }

    private fun checks(
        config: Config,
        changed: ChangedPaths,
        start: StartState
    ): CheckResult {
        val existing = changed.existing
        val on = config.hookEnabled("tests")
        val tested = if (on) Scanner(root, config).files.scanned(existing) else emptyList()
        val scan =
            if (tested.isEmpty()) {
                CheckResult()
            } else {
                tests.runSafely(root, config, CheckTarget.Files(tested.map(Path::of)), start::changed)
            }
        // ADR-008 the baseline of the working tree against HEAD, also without a changed file, since a shell command can
        // raise the baseline
        val guard = if (on) guarded(root, config, HEAD, advised = start::changed) else CheckResult()
        val stopTexts = config.bool("hook.stop-texts") == true
        val texts = if (stopTexts) textChecks(root, config, existing) else CheckResult()
        val found = scan + guard + texts
        val directive = SuppressionExample(config).directive()
        val advice = "Fix each finding as described in its message, or allow a justified finding with `$directive`."
        // ADR-005 a suppression comment covers a finding of a rule of the scan or of check-comments, but no finding of
        // the comparison of the tests, of the baseline guard, of a Markdown file, of the configuration, or of a
        // suppression comment, and no failure to compare a file
        return if (found.issues.none { it.suppressible && start.changed(it.path) }) {
            found
        } else {
            found + CheckResult(notes = listOf(row(ADVICE, advice)))
        }
    }

    // ADR-034 what the session weakens: the changed files against their state at its start, or against HEAD without one
    private fun weakened(
        config: Config,
        changed: ChangedPaths,
        start: StartState
    ): CheckResult {
        val paths = listOf(changed.existing, changed.deleted, start.touched).flatten()
        return weakening(root, config, start.tree ?: GitTree(root, HEAD), paths)
    }

    // ADR-034 what the files that the session left alone weaken against HEAD
    private fun earlier(
        config: Config,
        changed: ChangedPaths,
        start: StartState
    ): List<Issue> {
        if (start.tree == null) return emptyList()
        val compared = weakening(root, config, GitTree(root, HEAD), changed.existing + changed.deleted)
        return compared.issues.filterNot { start.changed(it.path) }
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

    private companion object {
        private const val HEAD = "HEAD"
        private const val DOCUMENTS = "review-documents"
        private const val CHANGED_CONFIGURATION = "changed-configuration-file"
        private const val ADVICE = "advice"
    }
}

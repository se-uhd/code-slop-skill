package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.check.Check
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.CheckTarget
import de.seuhd.codeslop.cli.check.Issue
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.tests.BaselineGuard
import de.seuhd.codeslop.cli.tests.Scanner
import de.seuhd.codeslop.cli.tests.TestScanCheck
import de.seuhd.codeslop.cli.util.Git
import de.seuhd.codeslop.cli.util.sha256
import java.nio.file.Path

/**
 * The command `check-files`: the checks of the files that an edit changed, in the worktrees of the repository of
 * [root]. A Markdown file goes to `check-markdown`, a file in a language with an adapter to `check-comments`, and a
 * test file to `scan-tests`. A change of the baseline or of a configuration file goes to the check of
 * `check-baseline` (ADR 008). Each worktree uses the configuration of its HEAD. The command keeps only the
 * findings on the lines that differ from HEAD, and with a session, a finding without a line only once (ADR 016).
 */
class FileChecks(
    root: Path,
    private val tests: Check = TestScanCheck()
) {
    private val worktrees = Worktrees(root)

    /** The findings in the files [paths], absolute paths, with the state of the session [sessionId] if one is given. */
    fun check(
        paths: List<Path>,
        sessionId: String?
    ): CheckResult =
        worktrees.group(paths).entries.fold(CheckResult()) { sum, [worktree, files] ->
            val config = ReviewRequirement.config(worktree)
            val relative = worktrees.relative(worktree, files)
            val found = checks(worktree, config, relative, worktrees.named(worktree, files))
            sum + focused(worktree, relative, found, sessionId)
        }

    private fun checks(
        root: Path,
        config: Config,
        relative: List<String>,
        named: List<String>
    ): CheckResult {
        val tested = Scanner(root, config).files.scanned(relative)
        val scan =
            if (tested.isNotEmpty() && config.hookEnabled("tests")) {
                tests.runSafely(root, config, CheckTarget.Files(tested.map { Path.of(it) })).blocking()
            } else {
                CheckResult()
            }
        return textChecks(root, config, relative) + scan + baseline(root, config, named)
    }

    private fun baseline(
        root: Path,
        config: Config,
        named: List<String>
    ): CheckResult {
        if (!config.hookEnabled("tests")) return CheckResult()
        val guard = BaselineGuard(root, config)
        val base = guard.at("HEAD")
        return if (guard.concerns(named, base)) guarded(root, config, base, "HEAD") else CheckResult()
    }

    // ADR-016 the findings on the lines that differ from HEAD, and a finding without a line once per session. A finding
    // in a file that the call did not name, such as a finding of the check of `check-baseline`, stays
    private fun focused(
        root: Path,
        relative: List<String>,
        result: CheckResult,
        sessionId: String?
    ): CheckResult {
        val lines = relative.associateWith { changedLines(root, it) }
        val wholes = result.issues.filter { it.line == null && it.path in lines }.map(::digest)
        var reported = emptySet<String>()
        if (sessionId != null && wholes.isNotEmpty()) {
            Session(Session.stateDir(worktrees.commonDir(root)), sessionId).update { record ->
                reported = record.reported.toSet()
                record.copy(reported = (record.reported + wholes).distinct())
            }
        }
        val kept =
            result.issues.filter { issue ->
                val line = issue.line
                when {
                    line == null -> digest(issue) !in reported
                    issue.path !in lines -> true
                    else -> lines[issue.path]?.contains(line) ?: true
                }
            }
        return result.copy(issues = kept)
    }

    private companion object {
        val HUNK = Regex("""^@@ -\d+(?:,\d+)? \+(\d+)(?:,(\d+))? @@""", RegexOption.MULTILINE)

        // ADR-016 the lines of the file that `git diff HEAD` shows as added, or null for every line of a file that HEAD
        // lacks. The diff reads the file as text without a text conversion, whatever attribute marks it
        fun changedLines(
            root: Path,
            path: String
        ): Set<Int>? {
            val tracked = Git.run(root, "cat-file", "-e", "HEAD:$path") != null
            val args =
                listOf("diff", "--no-color", "--no-ext-diff", "--no-textconv", "--text", "-U0", "HEAD", "--", path)
            val diff = if (tracked) Git.run(root, *args.toTypedArray()) else null
            return diff?.let { HUNK.findAll(it) }?.flatMapTo(sortedSetOf()) { hunk ->
                val start = hunk.groupValues[1].toInt()
                val count = hunk.groupValues[2].ifEmpty { "1" }.toInt()
                (start until start + count).asSequence()
            }
        }

        fun digest(issue: Issue): String = sha256("${issue.path}\u0000${issue.message}")
    }
}

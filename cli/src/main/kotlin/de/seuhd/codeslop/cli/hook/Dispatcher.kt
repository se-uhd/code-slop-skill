package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.check.Check
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.CheckTarget
import de.seuhd.codeslop.cli.checks.Checks
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.tests.TestFiles
import de.seuhd.codeslop.cli.tests.TestScanCheck
import de.seuhd.codeslop.cli.util.Git
import java.nio.file.Files
import java.nio.file.Path

/**
 * Dispatches a hook event of Claude Code, Codex, or pi to the checks: a commit to the commit check and the test
 * scanner, an edited file to the Markdown check, which first writes what it generates, the test scanner, or the comment
 * check, and the end of a turn to the test scanner over the test files that the session touched (ADR 010). It acts
 * only in the worktrees of the repository of [project], or in any repository when [project] is null.
 */
class Dispatcher(
    project: Path?,
    private val tests: Check = TestScanCheck()
) {
    private val worktrees = Worktrees(project)
    private val stopHook = StopHook(worktrees, tests)

    fun handle(event: HookEvent): HookOutput = if (event.isStop) stopHook.handle(event) else postToolUse(event)

    private fun postToolUse(event: HookEvent): HookOutput {
        val result =
            if (event.tool == "bash") {
                event.command
                    ?.let { Commands.commitDirectories(it, event.cwd) }
                    .orEmpty()
                    .mapNotNull(worktrees::of)
                    .fold(CheckResult()) { sum, root -> sum + commit(root) }
            } else {
                worktrees.group(Commands.editedFiles(event)).entries.fold(CheckResult()) { sum, (root, files) ->
                    worktrees.session(root, event.sessionId).update { record ->
                        record.copy(touched = (record.touched + files.map { it.toString() }).distinct())
                    }
                    sum + edits(root, files)
                }
            }
        return HookOutput.of(result)
    }

    private fun commit(root: Path): CheckResult {
        if (Git.run(root, "rev-parse", "-q", "--verify", "HEAD") == null) return CheckResult()
        val config = Config.load(root)
        val notes = gitHooksNote(root, config)
        val target = CheckTarget.Commits("HEAD^!")
        val message = if (config.hookEnabled("commit")) Checks.commit.runSafely(root, config, target) else CheckResult()
        val tests = if (config.hookEnabled("tests")) tests.runSafely(root, config, target) else CheckResult()
        return CheckResult(notes = notes) +
            message.withAdvice("Rewrite the message with git commit --amend before the commit leaves this clone.") +
            tests.withAdvice("Fix the tests and amend the commit, or allow a justified case: $ALLOW.")
    }

    private fun edits(
        root: Path,
        files: List<Path>
    ): CheckResult {
        val config = Config.load(root)
        val testFiles = TestFiles(config)
        val relative = worktrees.relative(root, files)
        val markdown = relative.filter { it.lowercase().endsWith(".md") }
        val tested = relative.filter(testFiles::isTest)
        val code = relative.filter { Languages.of(it) != null }
        return listOf(
            Triple("markdown", Checks.markdown, markdown),
            Triple("tests", tests, tested),
            Triple("comments", Checks.comments, code)
        ).filter { (key, _, paths) -> paths.isNotEmpty() && config.hookEnabled(key) }
            .fold(CheckResult()) { sum, (key, check, paths) ->
                val target = CheckTarget.Files(paths.map { Path.of(it) })
                sum + check.runSafely(root, config, target, fix = key == "markdown")
            }
    }

    private fun gitHooksNote(
        root: Path,
        config: Config
    ): List<String> {
        val expected = config.string("hook.git-hooks-path") ?: ".githooks"
        if (expected.isEmpty() || !Files.isDirectory(root.resolve(expected))) return emptyList()
        return if (Git.run(root, "config", "core.hooksPath") == expected) {
            emptyList()
        } else {
            listOf(
                "The Git hooks of this repository are off in this clone, so git does not check a message before the " +
                    "commit. Run mise install, which enables them with git config core.hooksPath $expected."
            )
        }
    }

    private fun CheckResult.withAdvice(advice: String): CheckResult =
        if (violations.isEmpty()) this else copy(notes = notes + advice)

    private companion object {
        const val ALLOW = "code-slop: allow <ID> <reason>"
    }
}

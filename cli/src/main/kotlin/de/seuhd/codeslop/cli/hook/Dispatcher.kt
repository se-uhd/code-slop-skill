package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.check.Check
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.CheckTarget
import de.seuhd.codeslop.cli.checks.Checks
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.tests.Baseline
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

    fun handle(event: HookEvent): HookOutput =
        when {
            event.isStop -> stopHook.handle(event)
            event.name == "UserPromptSubmit" -> prompt(event)
            else -> postToolUse(event)
        }

    /**
     * The start of a turn: records the HEAD of each worktree, so that a later commit check sees whether HEAD moved, and
     * deletes the records of sessions that ended long ago.
     */
    private fun prompt(event: HookEvent): HookOutput {
        (worktrees.of(event.cwd) ?: worktrees.project?.let(worktrees::of))?.let { root ->
            Session.prune(Session.stateDir(worktrees.commonDir(root)))
            worktrees.session(root, event.sessionId).update { it.copy(heads = Git.worktreeHeads(root)) }
        }
        return HookOutput(CheckResult.EXIT_CLEAN)
    }

    private fun postToolUse(event: HookEvent): HookOutput {
        val result =
            if (event.tool in SHELLS) {
                event.command
                    ?.let { Commands.commitDirectories(it, event.cwd) }
                    .orEmpty()
                    .mapNotNull(worktrees::of)
                    .distinct()
                    .filter { root -> headMoved(root, event.sessionId) }
                    .fold(CheckResult()) { sum, root -> sum + commit(root) }
            } else {
                worktrees.group(Commands.editedFiles(event)).entries.fold(CheckResult()) { sum, (root, files) ->
                    worktrees.session(root, event.sessionId).update { record ->
                        record.copy(touched = (record.touched + files.map { it.toString() }).distinct())
                    }
                    sum + edits(root, files)
                }
            }
        return HookOutput.of(result, event.name)
    }

    /**
     * Whether HEAD of the worktree [root] moved since the session saw it last, which a command that names `git commit`
     * needs before its commit is checked. Without a record, such as after a client that sends no `UserPromptSubmit`,
     * HEAD counts as moved.
     */
    private fun headMoved(
        root: Path,
        sessionId: String?
    ): Boolean {
        val head = Git.run(root, "rev-parse", "-q", "--verify", "HEAD") ?: return false
        var seen: String? = null
        worktrees.session(root, sessionId).update { record ->
            seen = record.heads[root.toString()]
            record.copy(heads = record.heads + (root.toString() to head))
        }
        return seen != head
    }

    private fun commit(root: Path): CheckResult {
        val config = Config.committed(root)
        val notes = gitHooksNote(root, config)
        val target = CheckTarget.Commits("HEAD^!")
        val message = if (config.hookEnabled("commit")) Checks.commit.runSafely(root, config, target) else CheckResult()
        val tests =
            if (config.hookEnabled("tests")) {
                tests.runSafely(root, config, target) + weakened(root, config, "HEAD^", Git.commitFiles(root, "HEAD"))
            } else {
                CheckResult()
            }
        return CheckResult(notes = notes) +
            message.withAdvice("Rewrite the message with git commit --amend before the commit leaves this clone.") +
            tests.withAdvice("Fix the tests and amend the commit, or allow a justified case: $ALLOW.")
    }

    private fun edits(
        root: Path,
        files: List<Path>
    ): CheckResult {
        val config = Config.committed(root)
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
            } + baseline(root, config, relative)
    }

    /** A2 after an edit of the baseline: a count above the one at HEAD, or a new entry. */
    private fun baseline(
        root: Path,
        config: Config,
        edited: List<String>
    ): CheckResult {
        val path = config.string("tests.baseline") ?: Baseline.DEFAULT_PATH
        return if (path in edited &&
            config.hookEnabled("tests")
        ) {
            weakened(root, config, "HEAD", listOf(path))
        } else {
            CheckResult()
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

        /** The shell tools: `Bash` of Claude Code and Codex, and `bash` and `powershell` of pi. */
        private val SHELLS = setOf("bash", "powershell")
    }
}

package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.check.Check
import de.seuhd.codeslop.cli.check.CheckRequest
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.CheckTarget
import de.seuhd.codeslop.cli.checks.Checks
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.json.Json
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.tests.TestFiles
import de.seuhd.codeslop.cli.tests.TestScanCheck
import de.seuhd.codeslop.cli.util.Git
import java.nio.file.Files
import java.nio.file.Path

/**
 * Dispatches a hook event of Claude Code, Codex, or pi to the checks: a commit to the commit check and the test
 * scanner, an edited file to the Markdown check, which first writes what it generates, the test scanner, or the comment
 * check, and the end of a turn to the test scanner over the changed test files. It acts only in the worktrees of the
 * repository of [project], or in any repository when [project] is null.
 */
class Dispatcher(
    private val project: Path?,
    private val tests: Check = TestScanCheck()
) {
    private val projectCommonDir = project?.let(Git::commonDir)

    fun handle(event: HookEvent): HookOutput = if (event.isStop) stop(event) else postToolUse(event)

    private fun postToolUse(event: HookEvent): HookOutput {
        val result =
            if (event.tool == "bash") {
                event.command
                    ?.let { Commands.commitDirectories(it, event.cwd) }
                    .orEmpty()
                    .mapNotNull(::worktree)
                    .fold(CheckResult()) { sum, root -> sum + commit(root) }
            } else {
                Commands
                    .editedFiles(event)
                    .groupBy { file -> worktree(file.parent) }
                    .filterKeys { it != null }
                    .entries
                    .fold(CheckResult()) { sum, (root, files) -> sum + edits(root!!, files) }
            }
        return HookOutput.of(result)
    }

    private fun commit(root: Path): CheckResult {
        if (Git.run(root, "rev-parse", "-q", "--verify", "HEAD") == null) return CheckResult()
        val config = Config.load(root)
        val notes = gitHooksNote(root, config)
        val target = CheckTarget.Commits("HEAD^!")
        val message = if (enabled(config, "commit")) run(Checks.commit, root, config, target) else CheckResult()
        val tests = if (enabled(config, "tests")) run(tests, root, config, target) else CheckResult()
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
        val relative =
            files
                .filter { Files.isRegularFile(it) }
                .map { root.relativize(it.toRealPath()).toString() }
                .filter { !Git.ignored(root, it) }
        val markdown = relative.filter { it.lowercase().endsWith(".md") }
        val tested = relative.filter(testFiles::isTest)
        val code = relative.filter { Languages.of(it) != null }
        return listOf(
            Triple("markdown", Checks.markdown, markdown),
            Triple("tests", tests, tested),
            Triple("comments", Checks.comments, code)
        ).filter { (key, _, paths) -> paths.isNotEmpty() && enabled(config, key) }
            .fold(CheckResult()) { sum, (key, check, paths) ->
                sum + run(check, root, config, CheckTarget.Files(paths.map { Path.of(it) }), fix = key == "markdown")
            }
    }

    private fun stop(event: HookEvent): HookOutput {
        val root = worktree(event.cwd)
        val config = root?.let { Config.load(it) }
        return if (root == null || config == null || !enabled(config, "stop")) {
            HookOutput(CheckResult.EXIT_CLEAN)
        } else {
            stop(event, root, config)
        }
    }

    private fun stop(
        event: HookEvent,
        root: Path,
        config: Config
    ): HookOutput {
        val testFiles = TestFiles(config)
        val changed = Git.changedFiles(root).filter(testFiles::isTest).map { Path.of(it) }
        val result = if (changed.isEmpty()) CheckResult() else run(tests, root, config, CheckTarget.Files(changed))
        val gitDir = Git.run(root, "rev-parse", "--absolute-git-dir")?.let(Path::of) ?: root.resolve(".git")
        val maxBlocks = config.int("hook.stop-blocks") ?: StopGuard.DEFAULT_MAX_BLOCKS
        val guard = StopGuard(StopGuard.stateFile(gitDir, event.sessionId), maxBlocks)
        val decision = guard.decide(result.violations.map { it.toString() }, event.stopHookActive)
        val json =
            when {
                decision is StopGuard.Decision.Block -> {
                    mapOf("decision" to "block", "reason" to decision.reason)
                }

                decision is StopGuard.Decision.Allow && decision.message != null -> {
                    mapOf("systemMessage" to decision.message)
                }

                result.failures.isNotEmpty() -> {
                    mapOf("systemMessage" to result.failures.joinToString("\n"))
                }

                else -> {
                    null
                }
            }
        return HookOutput(CheckResult.EXIT_CLEAN, json?.let(Json::write).orEmpty())
    }

    private fun run(
        check: Check,
        root: Path,
        config: Config,
        target: CheckTarget,
        fix: Boolean = false
    ): CheckResult =
        runCatching { check.check(CheckRequest(root, config, target, fix)) }
            .getOrElse { CheckResult(failures = listOf("${check.name} failed: $it")) }

    /** The root of the worktree that holds [dir], if it belongs to the repository of the project. */
    private fun worktree(dir: Path): Path? {
        val root = Git.toplevel(dir) ?: return null
        return root.takeIf { projectCommonDir == null || Git.commonDir(root) == projectCommonDir }
    }

    private fun enabled(
        config: Config,
        key: String
    ): Boolean = config.bool("hook.$key") != false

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

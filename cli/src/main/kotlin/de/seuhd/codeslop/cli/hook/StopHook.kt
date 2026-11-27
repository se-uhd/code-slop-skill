package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.check.Check
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.CheckTarget
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.json.Json
import de.seuhd.codeslop.cli.tests.Baseline
import de.seuhd.codeslop.cli.tests.TestFiles
import java.nio.file.Path

/**
 * The end of a turn: scans the test files that the session touched (ADR 010) and lets the [StopGuard] decide whether
 * the agent goes on (ADR 003). The turn belongs to the worktree of its `cwd`, or to the project when the agent ended
 * the turn outside of it.
 */
class StopHook(
    private val worktrees: Worktrees,
    private val tests: Check
) {
    fun handle(event: HookEvent): HookOutput {
        val root = worktrees.of(event.cwd) ?: worktrees.project?.let(worktrees::of)
        return if (root == null) HookOutput(CheckResult.EXIT_CLEAN) else handle(event, root)
    }

    private fun handle(
        event: HookEvent,
        root: Path
    ): HookOutput {
        val config = Config.committed(root)
        val session = worktrees.session(root, event.sessionId)
        val touched = session.read().touched
        val result = if (config.hookEnabled("stop")) scan(touched) + weakened(touched, root) else CheckResult()
        val maxBlocks = config.int("hook.stop-blocks") ?: StopGuard.DEFAULT_MAX_BLOCKS
        val guard = StopGuard(StopGuard.stateFile(worktrees.commonDir(root), event.sessionId), maxBlocks)
        val decision = guard.decide(result.violations.map { it.toString() }, event.stopHookActive)
        if (decision is StopGuard.Decision.Allow) session.update { it.copy(touched = emptyList()) }
        val note = if (result.violations.isEmpty()) "" else uncommitted(root)
        val json =
            when {
                decision is StopGuard.Decision.Block -> {
                    mapOf("decision" to "block", "reason" to decision.reason + note)
                }

                decision is StopGuard.Decision.Allow && decision.message != null -> {
                    mapOf("systemMessage" to decision.message + note)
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

    /** A note on a change of the configuration that the hook ignores until a commit, or an empty string. */
    private fun uncommitted(root: Path): String =
        Config
            .uncommitted(root)
            ?.let { "\n$it has changes that are not committed, and the hook reads the configuration of HEAD." }
            .orEmpty()

    /**
     * A2: what the [touched] files weaken against HEAD, by the worktree of each, and a baseline of the worktree [root]
     * that allows more than at HEAD, also after an edit through the shell.
     */
    private fun weakened(
        touched: List<String>,
        root: Path
    ): CheckResult {
        val files = touched.mapNotNull { runCatching { Path.of(it) }.getOrNull() }
        val groups = worktrees.group(files).toMutableMap().apply { putIfAbsent(root, emptyList()) }
        return groups.entries.fold(CheckResult()) { sum, (worktree, paths) ->
            val config = Config.committed(worktree)
            val baseline = config.string("tests.baseline") ?: Baseline.DEFAULT_PATH
            val relative = (worktrees.relative(worktree, paths) + baseline).distinct()
            if (config.hookEnabled("tests")) sum + weakened(worktree, config, "HEAD", relative) else sum
        }
    }

    /** The scan of the test files among the [touched] files, by the configuration of the worktree of each. */
    private fun scan(touched: List<String>): CheckResult {
        val files = touched.mapNotNull { runCatching { Path.of(it) }.getOrNull() }
        return worktrees.group(files).entries.fold(CheckResult()) { sum, (root, paths) ->
            val config = Config.committed(root)
            val tested = worktrees.relative(root, paths).filter(TestFiles(config)::isTest)
            if (tested.isEmpty()) sum else sum + tests.runSafely(root, config, CheckTarget.Files(tested.map(Path::of)))
        }
    }
}

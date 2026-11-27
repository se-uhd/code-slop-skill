package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.check.Check
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.CheckTarget
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.json.Json
import de.seuhd.codeslop.cli.tests.BaselineGuard
import de.seuhd.codeslop.cli.tests.HatchExample
import de.seuhd.codeslop.cli.tests.TestFiles
import java.nio.file.Path

/**
 * The end of a turn: scans the test files that the session touched (ADR 010), checks the texts of the touched files
 * where `[hook] stop-texts` asks for it, compares the baseline with the start of the turn (ADR 012), and lets the
 * [StopGuard] decide whether the agent goes on (ADR 003). The turn belongs to the
 * worktree of its `cwd`, or to the project when the agent ended the turn outside of it.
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
        val session = worktrees.session(root, event.sessionId)
        val record = session.read()
        val config = Config.committed(root, record.start(root))
        val weakened = if (config.hookEnabled("stop")) weakened(record, root) else CheckResult()
        val result = if (config.hookEnabled("stop")) scan(record) + weakened + texts(record) else CheckResult()
        val maxBlocks = config.int("hook.stop-blocks") ?: StopGuard.DEFAULT_MAX_BLOCKS
        val stateFile = StopGuard.stateFile(worktrees.commonDir(root), event.sessionId)
        val guard = StopGuard(stateFile, maxBlocks, HatchExample(config).directive())
        val decision = guard.decide(result.violations.map { it.toString() }, event.stopHookActive)
        if (decision is StopGuard.Decision.Allow) session.update { it.copy(touched = emptyList()) }
        val advice = weakened.notes.joinToString("") { "\n$it" }
        val note = if (result.violations.isEmpty()) "" else advice + uncommitted(root, record.start(root))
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

    /**
     * A note on a change of the configuration since the commit [start] of the turn, which the hook ignores until the
     * next turn after its commit, or an empty string.
     */
    private fun uncommitted(
        root: Path,
        start: String
    ): String =
        Config
            .uncommitted(root, start)
            ?.let {
                "\n$it differs from the configuration that the hook reads, which HEAD held at the start of the turn."
            }.orEmpty()

    /**
     * A2: what the touched files of [record] weaken against HEAD, by the worktree of each, and a baseline of these
     * worktrees and of the worktree [root] that allows more than at the start of the turn, or than at HEAD when the
     * record has no baseline of the worktree, also after an edit through the shell or a commit (ADR 012).
     */
    private fun weakened(
        record: Session.Record,
        root: Path
    ): CheckResult {
        val files = record.touched.mapNotNull { runCatching { Path.of(it) }.getOrNull() }
        val groups = worktrees.group(files).toMutableMap().apply { putIfAbsent(root, emptyList()) }
        return groups.entries.fold(CheckResult()) { sum, (worktree, paths) ->
            val config = Config.committed(worktree, record.start(worktree))
            if (!config.hookEnabled("tests")) return@fold sum
            val start = record.baselines[worktree.toString()]
            val base = start ?: BaselineGuard(worktree, config).at("HEAD")
            val label = if (start == null) "HEAD" else "the start of the turn"
            sum + weakened(worktree, config, "HEAD", worktrees.relative(worktree, paths)) +
                guarded(worktree, config, base, label)
        }
    }

    /**
     * The checks of the texts of the touched files of [record], the Markdown files and the comments of code, in each
     * worktree whose configuration sets `[hook] stop-texts`, so that the turn does not end while they have findings.
     */
    private fun texts(record: Session.Record): CheckResult =
        touched(record) { root, config, relative ->
            val on = config.bool("hook.stop-texts") == true
            if (on) textChecks(root, config, relative, fix = false) else CheckResult()
        }

    /** The scan of the test files among the touched files of [record], by the configuration of the worktree of each. */
    private fun scan(record: Session.Record): CheckResult =
        touched(record) { root, config, relative ->
            val tested = relative.filter(TestFiles(config)::isTest)
            val target = CheckTarget.Files(tested.map(Path::of))
            if (tested.isEmpty()) CheckResult() else tests.runSafely(root, config, target)
        }

    /**
     * The sum of [check] over the worktrees of the touched files of [record], each with the configuration of the start
     * of the turn and its touched files relative to its root.
     */
    private fun touched(
        record: Session.Record,
        check: (Path, Config, List<String>) -> CheckResult
    ): CheckResult {
        val files = record.touched.mapNotNull { runCatching { Path.of(it) }.getOrNull() }
        return worktrees.group(files).entries.fold(CheckResult()) { sum, (root, paths) ->
            sum + check(root, Config.committed(root, record.start(root)), worktrees.relative(root, paths))
        }
    }
}

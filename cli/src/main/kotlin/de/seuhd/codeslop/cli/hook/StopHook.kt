package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.check.Check
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.CheckTarget
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.json.Json
import de.seuhd.codeslop.cli.tests.BaselineGuard
import de.seuhd.codeslop.cli.tests.ExemptionExample
import de.seuhd.codeslop.cli.tests.Scanner
import java.nio.file.Path

/**
 * The end of a turn. It scans the test files that the session touched (ADR 010), and the texts of the touched files
 * where `[hook] stop-texts` asks for it. It compares the baseline with the one at the start of the turn (ADR 012). The
 * [StopGuard] then decides whether the agent goes on (ADR 003). The turn belongs to the worktree of its `cwd`, or to
 * the project when the agent ended the turn outside of it. The notes of the [PushWatch] and the [Reminder] go only to
 * the user (ADR 016), where the turn or the upstream commit of the branch requires review records.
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
        val config = worktrees.config(root, record)
        val stop = config.hookEnabled("stop")
        val touched = if (stop) touched(record) else emptyMap()
        val weakened = if (stop) weakened(record, root, touched) else CheckResult()
        val result = if (stop) scan(record, touched) + weakened + texts(record, touched) else CheckResult()
        val stateFile = StopGuard.stateFile(worktrees.commonDir(root), event.sessionId)
        val guard = StopGuard(stateFile, StopGuard.maxBlocks(config), ExemptionExample(config).directive())
        val decision = guard.decide(result.violations.map { it.toString() }, event.stopHookActive)
        val scanned = record.touched.toSet()
        if (decision is StopGuard.Decision.Allow) session.update { it.copy(touched = it.touched - scanned) }
        val advice = weakened.notes.joinToString("") { "\n$it" }
        val note = if (result.violations.isEmpty()) "" else advice + uncommitted(root, record.start(root))
        val json =
            when {
                decision is StopGuard.Decision.Block -> {
                    mapOf("decision" to "block", "reason" to decision.reason + note)
                }

                decision is StopGuard.Decision.Allow && decision.message != null -> {
                    mapOf(SYSTEM_MESSAGE to decision.message + note)
                }

                result.failures.isNotEmpty() -> {
                    mapOf(SYSTEM_MESSAGE to result.failures.joinToString("\n"))
                }

                else -> {
                    null
                }
            }
        // ADR-016 the notes for the user only, which the Stop guard of ADR 003 never counts as findings
        val required = ReviewHooks.required(root, config, worktrees::committed)
        val common = worktrees.commonDir(root)
        val watch = if (required || PushWatch.audited(root, common)) PushWatch(root, config, common) else null
        val pushes = watch?.notes().orEmpty()
        val reminder =
            Reminder(root, common = common).takeIf { required }?.note(config, event.sessionId, worktrees::committed)
        val user = pushes + listOfNotNull(reminder)
        val output = HookOutput(CheckResult.EXIT_CLEAN, withUser(json, user)?.let(Json::write).orEmpty())
        watch?.shown(pushes)
        return output
    }

    private fun withUser(
        json: Map<String, String>?,
        user: List<String>
    ): Map<String, String>? {
        if (user.isEmpty()) return json
        val message = (listOfNotNull(json?.get(SYSTEM_MESSAGE)) + user).joinToString("\n")
        return json.orEmpty() + (SYSTEM_MESSAGE to message)
    }

    private fun uncommitted(
        root: Path,
        start: String
    ): String =
        Config
            .uncommitted(root, start)
            ?.let {
                "\n$it differs from the configuration that the hook reads, which HEAD held at the start of the turn."
            }.orEmpty()

    private fun touched(record: Session.Record): Map<Path, List<String>> {
        val files = record.touched.mapNotNull { runCatching { Path.of(it) }.getOrNull() }
        return worktrees.group(files).mapValues { (worktree, paths) -> worktrees.relative(worktree, paths) }
    }

    private fun weakened(
        record: Session.Record,
        root: Path,
        touched: Map<Path, List<String>>
    ): CheckResult {
        // ADR-012 the worktree of the turn also without touched files, since a raise through the shell counts as well
        val groups = touched.toMutableMap().apply { putIfAbsent(root, emptyList()) }
        return groups.entries.fold(CheckResult()) { sum, (worktree, paths) ->
            val config = worktrees.config(worktree, record)
            if (!config.hookEnabled("tests")) return@fold sum
            val start = record.baselines[worktree.toString()]
            val base = start ?: BaselineGuard(worktree, config).at("HEAD")
            val label = if (start == null) "HEAD" else "the start of the turn"
            sum + weakened(worktree, config, "HEAD", paths) +
                guarded(worktree, config, base, label)
        }
    }

    private fun texts(
        record: Session.Record,
        touched: Map<Path, List<String>>
    ): CheckResult =
        each(record, touched) { root, config, relative ->
            val on = config.bool("hook.stop-texts") == true
            if (on) textChecks(root, config, relative, fix = false) else CheckResult()
        }

    private fun scan(
        record: Session.Record,
        touched: Map<Path, List<String>>
    ): CheckResult =
        each(record, touched) { root, config, relative ->
            val tested = Scanner(root, config).files.scanned(relative)
            val target = CheckTarget.Files(tested.map(Path::of))
            if (tested.isEmpty()) CheckResult() else tests.runSafely(root, config, target).blocking()
        }

    private fun each(
        record: Session.Record,
        touched: Map<Path, List<String>>,
        check: (Path, Config, List<String>) -> CheckResult
    ): CheckResult =
        touched.entries.fold(CheckResult()) { sum, (root, relative) ->
            sum + check(root, worktrees.config(root, record), relative)
        }

    private companion object {
        const val SYSTEM_MESSAGE = "systemMessage"
    }
}

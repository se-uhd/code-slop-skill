package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.json.Json
import de.seuhd.codeslop.cli.tests.ExemptionExample
import java.nio.file.Path

/**
 * The parts of a session that a repository switches on in `[session]` of its `code-slop.toml`, which
 * `code-slop hook --session` runs. They check the briefs of subagents (`briefs`) and their reports (`reports`) before
 * they reach the other agent, and note the findings in the last reply of the agent at the next prompt (`replies`).
 * Each part is off by default, so that the hook configuration of the plugin does nothing in a repository that does
 * not switch it on. A reply never blocks.
 */
class SessionHook(
    private val worktrees: Worktrees,
    private val texts: TextRules
) {
    fun handle(event: HookEvent): HookOutput {
        val root =
            worktrees.of(event.cwd)?.takeIf { root ->
                PARTS.any {
                    Config.committed(root).bool("session.$it") ==
                        true
                }
            }
        return if (root == null) CLEAN else handle(event, root)
    }

    private fun handle(
        event: HookEvent,
        root: Path
    ): HookOutput {
        val session = worktrees.session(root, event.sessionId)
        val config = Config.committed(root, session.read().start(root))
        val on = { part: String -> config.bool("session.$part") == true }
        return when (event.name) {
            "PreToolUse" -> beforeTool(event, root, config, session, on)
            "SubagentStop" -> if (on("reports")) subagentStop(event, root, config) else CLEAN
            "Stop" -> if (on("replies") && event.agentId == null) reply(event, root, config, session) else CLEAN
            "UserPromptSubmit" -> prompt(session, on)
            else -> CLEAN
        }
    }

    private fun beforeTool(
        event: HookEvent,
        root: Path,
        config: Config,
        session: Session,
        on: (String) -> Boolean
    ): HookOutput {
        val report = Handovers.report(event)?.takeIf { on("reports") }
        val brief = if (report == null) Handovers.brief(event)?.takeIf { on("briefs") } else null
        val kind = if (report != null) SessionText.REPORT else SessionText.BRIEF
        val text = Text(kind.key, report ?: brief ?: return CLEAN)
        val findings = texts.check(root, config, kind, listOf(text))
        val guard = TextGuard(session, maxBlocks(config), ExemptionExample(config).directive())
        return HookOutput.beforeTool(guard.decide(kind, listOf(text), findings, canAsk = false, event.toolUseId))
    }

    private fun subagentStop(
        event: HookEvent,
        root: Path,
        config: Config
    ): HookOutput {
        val message = event.lastMessage?.takeIf { it.isNotBlank() } ?: return CLEAN
        val findings = texts.check(root, config, SessionText.REPORT, listOf(Text(SessionText.REPORT.key, message)))
        val state = StopGuard.stateFile(worktrees.commonDir(root), "${event.sessionId}-${event.agentId ?: "agent"}")
        val exemption = ExemptionExample(config).directive()
        val guard =
            StopGuard(
                state,
                maxBlocks(config),
                exemption,
                subject = "your report",
                advice = "Rewrite the report, or justify a case with the HTML comment `<!-- $exemption -->` in it"
            )
        val decision = guard.decide(findings.blocking.map { it.toString() }, event.stopHookActive)
        return if (decision is StopGuard.Decision.Block) {
            HookOutput(CheckResult.EXIT_CLEAN, Json.write(mapOf("decision" to "block", "reason" to decision.reason)))
        } else {
            CLEAN
        }
    }

    private fun reply(
        event: HookEvent,
        root: Path,
        config: Config,
        session: Session
    ): HookOutput {
        val message = event.lastMessage ?: return CLEAN
        val findings = texts.check(root, config, SessionText.REPLY, listOf(Text(SessionText.REPLY.key, message)))
        val lines = (findings.blocking + findings.notes).map { it.message }
        session.update { it.copy(reply = lines) }
        return CLEAN
    }

    private fun prompt(
        session: Session,
        on: (String) -> Boolean
    ): HookOutput {
        var findings = emptyList<String>()
        session.update { record ->
            findings = if (on("replies")) record.reply else emptyList()
            record.copy(reply = emptyList(), refusals = record.refusals - SESSION_KINDS)
        }
        return HookOutput.context(note(findings), "UserPromptSubmit")
    }

    private fun note(findings: List<String>): String? {
        if (findings.isEmpty()) return null
        val counted =
            findings.groupingBy { it }.eachCount().entries.joinToString("\n") { (finding, count) ->
                "- $finding" + if (count > 1) " ($count times)" else ""
            }
        return "code-slop: The previous reply has ${findings.size} findings of the writing rules of this " +
            "repository:\n$counted"
    }

    private fun maxBlocks(config: Config): Int = config.int("hook.stop-blocks") ?: StopGuard.DEFAULT_MAX_BLOCKS

    private companion object {
        private val CLEAN = HookOutput(CheckResult.EXIT_CLEAN)
        private val PARTS = listOf("briefs", "reports", "replies")
        private val SESSION_KINDS = setOf(SessionText.BRIEF.key, SessionText.REPORT.key)
    }
}

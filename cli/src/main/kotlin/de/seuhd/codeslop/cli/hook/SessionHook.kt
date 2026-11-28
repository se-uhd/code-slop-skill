package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.json.Json
import de.seuhd.codeslop.cli.tests.ExemptionExample
import de.seuhd.codeslop.cli.util.Git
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
        val root = worktrees.of(event.cwd)
        return when {
            root == null -> CLEAN
            event.name == "UserPromptSubmit" -> prompt(root, worktrees.session(root, event.sessionId))
            else -> parts(event, root)
        }
    }

    private fun parts(
        event: HookEvent,
        root: Path
    ): HookOutput {
        val session = worktrees.session(root, event.sessionId)
        // ADR-012 the configuration of HEAD at the last prompt, which no change in the turn can switch off
        val config = session.read().config(root)
        val on = { part: String -> config.bool("session.$part") == true }
        return when (event.name) {
            "PreToolUse" -> beforeTool(event, root, config, session, on)
            "SubagentStop" -> if (on("reports")) subagentStop(event, root, config) else CLEAN
            "Stop" -> if (on("replies") && event.agentId == null) reply(event, root, config, session) else CLEAN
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
        return HookOutput.beforeTool(guard.decide(kind, listOf(text), findings, event.client, event.toolUseId))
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
        val json =
            when (val decision = guard.decide(findings.blocking.map { it.toString() }, event.stopHookActive)) {
                is StopGuard.Decision.Block -> mapOf("decision" to "block", "reason" to decision.reason)
                is StopGuard.Decision.Allow -> decision.message?.let { mapOf("systemMessage" to it) }
            }
        return json?.let { HookOutput(CheckResult.EXIT_CLEAN, Json.write(it)) } ?: CLEAN
    }

    private fun reply(
        event: HookEvent,
        root: Path,
        config: Config,
        session: Session
    ): HookOutput {
        val message = event.lastMessage ?: return CLEAN
        val findings = texts.check(root, config, SessionText.REPLY, listOf(Text(SessionText.REPLY.key, message)))
        val lines = (findings.blocking + findings.notes).map { "${it.line ?: 1}: ${short(it.message)}" }
        session.update { it.copy(reply = lines) }
        return CLEAN
    }

    private fun prompt(
        root: Path,
        session: Session
    ): HookOutput {
        Session.prune(Session.stateDir(worktrees.commonDir(root)))
        val heads = Git.worktreeHeads(root)
        val file = Config.committedFile(root)
        val record = session.read()
        if (record == Session.Record() && record.started(root, heads, file).checks.none { it in PARTS }) return CLEAN
        var findings = emptyList<String>()
        session.update { current ->
            val started = current.started(root, heads, file)
            findings = if (started.config(root).bool("session.replies") == true) current.reply else emptyList()
            started.copy(reply = emptyList(), refusals = current.refusals - SESSION_KINDS, decisions = emptyMap())
        }
        return HookOutput.context(note(findings), "UserPromptSubmit")
    }

    private fun note(findings: List<String>): String? {
        if (findings.isEmpty()) return null
        val lines =
            findings
                .groupBy({
                    it.substringAfter(": ")
                }, { it.substringBefore(": ") })
                .entries
                .joinToString("\n") { (finding, numbers) ->
                    "- $finding on line${if (numbers.size > 1) "s" else ""} ${numbers.distinct().joinToString(", ")}"
                }
        return "code-slop: The previous reply has ${findings.size} findings of the writing rules of this " +
            "repository:\n$lines"
    }

    private fun short(message: String): String =
        QUOTE.replace(message) { match ->
            val words =
                match.groupValues[1]
                    .split(Regex("""\s+"""))
                    .filter { it.isNotEmpty() }
                    .size
            if (words > MAX_QUOTED_WORDS) "a passage of $words words" else match.value
        }

    private fun maxBlocks(config: Config): Int = config.int("hook.stop-blocks") ?: StopGuard.DEFAULT_MAX_BLOCKS

    private companion object {
        private val CLEAN = HookOutput(CheckResult.EXIT_CLEAN)
        private val PARTS = Session.SESSION_PARTS
        private val SESSION_KINDS = setOf(SessionText.BRIEF.key, SessionText.REPORT.key)
        private val QUOTE = Regex(""""([^"]*)"""")
        private const val MAX_QUOTED_WORDS = 4
    }
}

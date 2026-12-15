package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.json.Json
import de.seuhd.codeslop.cli.tests.ExemptionExample
import de.seuhd.codeslop.cli.util.Git
import java.nio.file.Path

/**
 * The session checks that `code-slop hook --session` runs and that a repository turns on in `[session]` of its
 * `code-slop.toml`. `briefs` and `reports` check the briefs to subagents and their reports before the other agent gets
 * them, and `replies` notes the findings in the agent's last reply at the next prompt. `deferred-work` asks the agent
 * about each passage of a report or a reply with a later time or open work, before the report goes back or the turn
 * ends (ADR 018 and ADR 019). Each check is off by default, so that the plugin hooks do nothing in other repositories.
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
            else -> sessionChecks(event, root)
        }
    }

    private fun sessionChecks(
        event: HookEvent,
        root: Path
    ): HookOutput {
        val session = worktrees.session(root, event.sessionId)
        // ADR-012 the configuration of HEAD at the last prompt, so that a change in the turn cannot turn a check off
        val config = session.read().config(root)
        val on = { check: String -> config.bool("session.$check") == true }
        return when (event.name) {
            "PreToolUse" -> beforeTool(event, root, config, session, on)
            "SubagentStop" -> if (on(REPORTS) || on(DEFERRED)) subagentStop(event, root, config, on) else CLEAN
            "Stop" -> if (event.agentId == null) reply(event, root, config, session, on) else CLEAN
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
        val report = Handovers.report(event)?.takeIf { on(REPORTS) || on(DEFERRED) }
        val brief = if (report == null) Handovers.brief(event)?.takeIf { on("briefs") } else null
        val kind = if (report != null) SessionText.REPORT else SessionText.BRIEF
        val text = Text(kind.key, report ?: brief ?: return CLEAN)
        val found = texts.check(root, config, kind, listOf(text))
        val checked = if (report != null && !on(REPORTS)) TextFindings(failures = found.failures) else found
        val guard = TextGuard(session, StopGuard.maxBlocks(config), ExemptionExample(config).directive())
        val decision = guard.decide(kind, listOf(text), checked, event.client, event.toolUseId, canAsk = event.canAsk)
        // ADR-019 a report goes back only after the subagent answers the question that the refused handback asks
        val asked = report?.let { ask(event, root, config, found, active = true) }
        return HookOutput.beforeTool(DeferredWorkQuestion.merged(decision, asked))
    }

    private fun subagentStop(
        event: HookEvent,
        root: Path,
        config: Config,
        on: (String) -> Boolean
    ): HookOutput {
        val message = event.lastMessage?.takeIf { it.isNotBlank() } ?: return CLEAN
        val found = texts.check(root, config, SessionText.REPORT, listOf(Text(SessionText.REPORT.key, message)))
        val state = StopGuard.stateFile(worktrees.commonDir(root), "${event.sessionId}-${agent(event)}")
        val exemption = ExemptionExample(config).directive()
        val advice = "Rewrite the report, or justify a case with the HTML comment `<!-- $exemption -->` in it"
        val guard = StopGuard(state, StopGuard.maxBlocks(config), exemption, subject = "your report", advice = advice)
        val active = event.stopHookActive
        val rewrite = if (on(REPORTS)) guard.decide(found.blocking.map { it.toString() }, active) else null
        val asked = ask(event, root, config, found, active)
        return stop(listOfNotNull(rewrite, asked))
    }

    private fun reply(
        event: HookEvent,
        root: Path,
        config: Config,
        session: Session,
        on: (String) -> Boolean
    ): HookOutput {
        val message = event.lastMessage?.takeIf { on(REPLIES) || on(DEFERRED) } ?: return CLEAN
        val findings = texts.check(root, config, SessionText.REPLY, listOf(Text(SessionText.REPLY.key, message)))
        if (on(REPLIES)) {
            val lines = (findings.blocking + findings.notes).map { "${it.line ?: 1}: ${short(it.message)}" }
            // ADR-019 a reply after a block, such as an answer to the question, keeps the findings of the earlier reply
            session.update { it.copy(reply = if (event.stopHookActive) (it.reply + lines).distinct() else lines) }
        }
        val asked = ask(event, root, config, findings, event.stopHookActive)
        return stop(listOf(asked))
    }

    private fun agent(event: HookEvent): String = event.agentId ?: "agent"

    // ADR-019 the question about the passages of a reply or a report in which the agent names work for later, with a
    // state file of its own
    private fun ask(
        event: HookEvent,
        root: Path,
        config: Config,
        findings: TextFindings,
        active: Boolean
    ): StopGuard.Decision {
        val kind = if (event.name == "Stop") SessionText.REPLY else SessionText.REPORT
        val guard = DeferredWorkQuestion.guard(worktrees.commonDir(root), config, kind, event.sessionId, agent(event))
        return guard.decide(DeferredWorkQuestion.quotes(findings), active, DeferredWorkQuestion.reasons(findings))
    }

    private fun stop(decisions: List<StopGuard.Decision>): HookOutput {
        val reasons = decisions.filterIsInstance<StopGuard.Decision.Block>().map { it.reason }
        val messages = decisions.filterIsInstance<StopGuard.Decision.Allow>().mapNotNull { it.message }
        val json =
            buildMap {
                if (reasons.isNotEmpty()) {
                    put("decision", "block")
                    put("reason", reasons.joinToString("\n\n"))
                }
                if (messages.isNotEmpty()) put("systemMessage", messages.joinToString("\n\n"))
            }
        return if (json.isEmpty()) CLEAN else HookOutput(CheckResult.EXIT_CLEAN, Json.write(json))
    }

    // ADR-001 the hook writes the record of the turn also without a session check. The launcher then reads the checks
    // from the record and does not hand a later event of the turn to the CLI. Where HEAD holds no configuration, the
    // hook only updates a record that exists
    private fun prompt(
        root: Path,
        session: Session
    ): HookOutput {
        Session.prune(Session.stateDir(worktrees.commonDir(root)))
        val heads = Git.worktreeHeads(root)
        val file = ReviewRequirement.committedFile(root, "HEAD")
        if (file == Session.Committed(null, null) && session.read() == Session.Record()) return CLEAN
        var findings = emptyList<String>()
        session.start { current ->
            // ADR-016 the main hook of the prompt decides whether the push guard applies to the turn
            val started = current.started(root, heads, Session.REVIEW_CHECK in current.checks, file)
            findings = if (started.config(root).bool("session.$REPLIES") == true) current.reply else emptyList()
            started.copy(reply = emptyList(), refusals = current.refusals - SESSION_KINDS, decisions = emptyMap())
        }
        return HookOutput.context(if (findings.isEmpty()) null else note(findings), "UserPromptSubmit")
    }

    private fun note(findings: List<String>): String {
        val lines =
            findings
                .groupBy({
                    it.substringAfter(": ")
                }, { it.substringBefore(": ") })
                .entries
                .joinToString("\n") { (finding, numbers) ->
                    "- $finding on line${if (numbers.size > 1) "s" else ""} ${numbers.distinct().joinToString(", ")}"
                }
        return "code-slop: The previous reply has ${findings.size} findings from the writing rules of this " +
            "repository:\n$lines"
    }

    private fun short(message: String): String =
        QUOTE.replace(message) { match ->
            val words = WORD.findAll(match.groupValues[1]).count()
            if (words > MAX_QUOTED_WORDS) "a passage of $words words" else match.value
        }

    private companion object {
        private val CLEAN = HookOutput(CheckResult.EXIT_CLEAN)
        private const val REPORTS = "reports"
        private const val REPLIES = "replies"
        private const val DEFERRED = "deferred-work"
        private val SESSION_KINDS = setOf(SessionText.BRIEF.key, SessionText.REPORT.key)
        private val QUOTE = Regex(""""([^"]*)"""")
        private val WORD = Regex("""\S+""")
        private const val MAX_QUOTED_WORDS = 4
    }
}

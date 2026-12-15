package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.json.Json
import java.nio.file.Files
import java.nio.file.Path

/**
 * The hook event fields that the dispatcher reads. Claude Code and Codex use the same field names, and the pi extension
 * sends events in the same form. `docs/design.md` lists the fields for each client.
 */
data class HookEvent(
    /** The event, such as `PreToolUse` before a tool call, `PostToolUse` after one, or `Stop` at the end of a turn. */
    val name: String,
    /** The tool in lowercase, such as a tool of [ShellGuard.SHELLS] or [ShellGuard.EDITS], or `agent`. */
    val tool: String,
    /** The command of a shell tool, or the patch for `apply_patch`. */
    val command: String?,
    /** The edited file, from `file_path` in Claude Code or `path` in pi. */
    val file: String?,
    val cwd: Path,
    /** Whether the agent continues because a Stop hook blocked the previous attempt to end the turn. */
    val stopHookActive: Boolean,
    val sessionId: String?,
    /** The tool input, `tool_input`, whose fields hold the text of a post, a brief, or a report. */
    val input: Map<*, *> = emptyMap<String, Any?>(),
    /** The tool call ID, `tool_use_id`, which all hooks of one call share. */
    val toolUseId: String? = null,
    /** The subagent that sends the event, `agent_id`, or null for the main agent. */
    val agentId: String? = null,
    /** The agent's last message at the end of a turn, `last_assistant_message`. */
    val lastMessage: String? = null,
    /** The client: the `client` field that the pi extension sends, `codex` for an event with `turn_id`, or `claude`. */
    val client: String = "claude",
    /** The tool result after a call, `tool_response`, such as the agent ID and the token usage of `Agent`. */
    val response: Any? = null,
    /** Whether the client can put a question to the user: false for Codex and for pi with `has_ui: false`. */
    val canAsk: Boolean = true
) {
    val isStop: Boolean get() = name == "Stop" || name == "SubagentStop"

    companion object {
        /** Parses [text], or returns null when [text] is not a JSON object. */
        fun parse(
            text: String,
            fallbackCwd: Path
        ): HookEvent? {
            val event = runCatching { Json.parse(text) }.getOrNull() as? Map<*, *> ?: return null
            val input = (event["tool_input"] as? Map<*, *>).orEmpty()
            val client =
                when {
                    event["client"] is String -> event["client"] as String
                    event.containsKey("turn_id") -> Answers.CODEX
                    else -> "claude"
                }
            val cwd =
                (event["cwd"] as? String)
                    ?.let { runCatching { Path.of(it) }.getOrNull() }
                    ?.takeIf { Files.isDirectory(it) } ?: fallbackCwd
            return HookEvent(
                name = event["hook_event_name"] as? String ?: "PostToolUse",
                tool = (event["tool_name"] as? String).orEmpty().lowercase(),
                command = input["command"] as? String,
                file = (input["file_path"] ?: input["path"]) as? String,
                cwd = cwd,
                stopHookActive = event["stop_hook_active"] == true,
                sessionId = event["session_id"] as? String,
                input = input,
                toolUseId = event["tool_use_id"] as? String,
                agentId = (event["agent_id"] as? String)?.takeIf { it.isNotEmpty() },
                lastMessage = event["last_assistant_message"] as? String,
                client = client,
                response = event["tool_response"],
                // ADR-016 a client that cannot ask the user gets a refusal or a note in place of a question
                canAsk = client != Answers.CODEX && event["has_ui"] != false
            )
        }
    }
}

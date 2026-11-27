package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.json.Json
import java.nio.file.Files
import java.nio.file.Path

/**
 * The fields of a hook event that the dispatcher reads. Claude Code and Codex pass the same names, and the pi extension
 * passes an event of the same form. `docs/design.md` lists the fields of each client.
 */
data class HookEvent(
    /** `PreToolUse` before a tool call, `PostToolUse` after one, or `Stop` at the end of a turn. */
    val name: String,
    /** The tool in lowercase: `bash`, `powershell`, `edit`, `write`, `multiedit`, or `apply_patch`. */
    val tool: String,
    /** The shell command of `bash`, or the patch of `apply_patch`. */
    val command: String?,
    /** The edited file: `file_path` of Claude Code, or `path` of pi. */
    val file: String?,
    val cwd: Path,
    /** Whether the agent continues because a Stop hook blocked the previous attempt to end the turn. */
    val stopHookActive: Boolean,
    val sessionId: String?,
    /** The input of the tool, `tool_input`, whose fields hold the text of a post, a brief, or a report. */
    val input: Map<*, *> = emptyMap<String, Any?>(),
    /** The ID of the tool call, `tool_use_id`, which the hooks of one call share. */
    val toolUseId: String? = null,
    /** The subagent that sends the event, `agent_id`, or null for the main agent. */
    val agentId: String? = null,
    /** The last message of the agent at the end of a turn, `last_assistant_message`. */
    val lastMessage: String? = null,
    /** The client: `codex` for an event with `turn_id`, the field `client` of the pi extension, or `claude`. */
    val client: String = "claude"
) {
    val isStop: Boolean get() = name == "Stop" || name == "SubagentStop"

    /**
     * Whether the client asks the user when a hook answers `ask` before a tool call: Claude Code, and the pi extension
     * with a UI. Codex 0.172 treats the answer as a failed hook and runs the call.
     */
    val canAsk: Boolean get() = client != "codex"

    companion object {
        /** Parses [text], or returns null when it is no JSON object. */
        fun parse(
            text: String,
            fallbackCwd: Path
        ): HookEvent? {
            val event = runCatching { Json.parse(text) }.getOrNull() as? Map<*, *> ?: return null
            val input = (event["tool_input"] as? Map<*, *>).orEmpty()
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
                client =
                    when {
                        event["client"] is String -> event["client"] as String
                        event.containsKey("turn_id") -> "codex"
                        else -> "claude"
                    }
            )
        }
    }
}

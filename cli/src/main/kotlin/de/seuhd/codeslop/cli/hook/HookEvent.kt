package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.json.Json
import java.nio.file.Files
import java.nio.file.Path

/**
 * The fields of a hook event that the dispatcher reads. Claude Code and Codex pass the same names, and the pi extension
 * passes an event of the same form. `docs/design.md` lists the fields of each client.
 */
data class HookEvent(
    /** `PostToolUse` after a tool call, or `Stop` at the end of a turn. */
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
    val sessionId: String?
) {
    val isStop: Boolean get() = name == "Stop" || name == "SubagentStop"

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
                sessionId = event["session_id"] as? String
            )
        }
    }
}

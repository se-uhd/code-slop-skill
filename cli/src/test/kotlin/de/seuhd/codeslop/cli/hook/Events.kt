package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.json.Json
import java.nio.file.Path

/**
 * Loads the recorded hook events of Claude Code, Codex, and pi from `src/test/resources/events/<client>/` and fills in
 * their placeholders.
 */
object Events {
    fun text(
        client: String,
        name: String,
        cwd: Path,
        file: String = "",
        command: String = "",
        active: Boolean = false,
        target: String = "",
        text: String = "",
        id: String = "call-1"
    ): String {
        val resource = Events::class.java.getResource("/events/$client/$name.json") ?: error("no event $client/$name")
        return resource
            .readText()
            .replace("{{CWD}}", cwd.toString())
            .replace("{{FILE}}", file)
            .replace("{{COMMAND}}", Json.write(command).drop(1).dropLast(1))
            .replace("{{ACTIVE}}", active.toString())
            .replace("{{TARGET}}", target)
            .replace("{{TEXT}}", Json.write(text).drop(1).dropLast(1))
            .replace("{{ID}}", id)
    }

    fun parse(
        client: String,
        name: String,
        cwd: Path,
        file: String = "",
        command: String = "",
        active: Boolean = false,
        target: String = "",
        text: String = "",
        id: String = "call-1"
    ): HookEvent =
        HookEvent.parse(text(client, name, cwd, file, command, active, target, text, id), cwd)
            ?: error("cannot parse $name")

    /** The PostToolUse event of an edit: Edit in Claude Code, apply_patch in Codex, and edit in pi. */
    fun edit(
        client: String,
        cwd: Path,
        file: String
    ): HookEvent =
        parse(
            client,
            if (client ==
                "codex"
            ) {
                "post-tool-use-apply-patch"
            } else {
                "post-tool-use-edit"
            },
            cwd,
            file
        )
}

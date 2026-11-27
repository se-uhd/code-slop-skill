package de.seuhd.codeslop.cli.hook

import java.nio.file.Path

/** The hook events of Claude Code, Codex, and pi in `src/test/resources/events/<client>/`, with their placeholders. */
object Events {
    val clients = listOf("claude", "codex", "pi")

    fun text(
        client: String,
        name: String,
        cwd: Path,
        file: String = "",
        command: String = "",
        active: Boolean = false,
        target: String = ""
    ): String {
        val resource = Events::class.java.getResource("/events/$client/$name.json") ?: error("no event $client/$name")
        return resource
            .readText()
            .replace("{{CWD}}", cwd.toString())
            .replace("{{FILE}}", file)
            .replace("{{COMMAND}}", command.replace("\"", "\\\""))
            .replace("{{ACTIVE}}", active.toString())
            .replace("{{TARGET}}", target)
    }

    fun parse(
        client: String,
        name: String,
        cwd: Path,
        file: String = "",
        command: String = "",
        active: Boolean = false,
        target: String = ""
    ): HookEvent =
        HookEvent.parse(text(client, name, cwd, file, command, active, target), cwd) ?: error("cannot parse $name")

    /** The event of an edit: Edit of Claude Code, apply_patch of Codex, and edit of pi. */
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

package de.seuhd.codeslop.cli.hook

import java.nio.file.Files
import java.nio.file.Path

/** Finds where a tool call runs `git commit` and which files it edits or removes. */
object Commands {
    private const val ARGUMENT_FORMS = """"[^"]*"|'[^']*'|[^\s;&|()]+"""
    private const val ARGUMENT = "(?:$ARGUMENT_FORMS)"
    private val gitCommit =
        Regex("""(?<![\w.-])git((?:\s+(?:-[Cc]\s+$ARGUMENT|-[-\w]+(?:=$ARGUMENT)?))*)\s+commit(?![\w-])""")
    private val directoryOption = Regex("""-C\s+($ARGUMENT_FORMS)""")
    private val cd = Regex("""(?:^|[;&|(\n])\s*cd\s+($ARGUMENT_FORMS)""")
    private const val BLANK = """(?U:[\s&&[^\n\r]])*"""

    // ADR-016 Codex reads a header of apply_patch after it trims Unicode whitespace from both ends of the line
    private val patchFile =
        Regex("""^$BLANK\*\*\* (Add File|Update File|Delete File|Move to): (.+?)$BLANK$""", RegexOption.MULTILINE)

    /**
     * The directories in which [command] runs `git commit`, starting from [cwd] and following each `cd` before the
     * commit and each `-C` option of git.
     */
    fun commitDirectories(
        command: String,
        cwd: Path
    ): List<Path> =
        gitCommit
            .findAll(command)
            .map { match ->
                var directory: Path? = cwd
                cd.findAll(command.substring(0, match.range.first)).forEach {
                    directory = directory?.let { dir -> resolve(dir, it.groupValues[1]) }
                }
                directoryOption.findAll(match.groupValues[1]).forEach {
                    directory = directory?.let { dir -> resolve(dir, it.groupValues[1]) }
                }
                directory?.takeIf { Files.isDirectory(it) }?.normalize() ?: cwd
            }.distinct()
            .toList()

    /**
     * The absolute paths of the files that a tool call edited, without the files that a patch deletes, with [home] as
     * the directory of `~`.
     */
    fun editedFiles(
        event: HookEvent,
        home: String = Posts.home()
    ): List<Path> =
        when (event.tool) {
            "apply_patch" -> {
                patchFiles(event.command.orEmpty(), event.cwd, home)
            }

            "edit", "write", "multiedit" -> {
                listOfNotNull(event.file?.removePrefix("@")?.let { resolve(event.cwd, it, home) })
            }

            else -> {
                emptyList()
            }
        }

    /** The absolute paths of the files that a Codex patch deletes or moves to another path, with [home] for `~`. */
    fun removedFiles(
        event: HookEvent,
        home: String = Posts.home()
    ): List<Path> {
        if (event.tool != "apply_patch") return emptyList()
        val files = linkedSetOf<Path>()
        var current: Path? = null
        for (match in patchFile.findAll(event.command.orEmpty())) {
            val path = resolve(event.cwd, match.groupValues[2], home) ?: continue
            when (match.groupValues[1]) {
                "Delete File" -> files.add(path)
                "Move to" -> current?.let(files::add)
                else -> current = path
            }
        }
        return files.toList()
    }

    private fun patchFiles(
        patch: String,
        cwd: Path,
        home: String
    ): List<Path> {
        val files = linkedSetOf<Path>()
        var current: Path? = null
        for (match in patchFile.findAll(patch)) {
            val path = resolve(cwd, match.groupValues[2], home) ?: continue
            when (match.groupValues[1]) {
                "Delete File" -> {
                    files.remove(path).also { current = null }
                }

                "Move to" -> {
                    current?.let(files::remove)
                    files.add(path)
                }

                else -> {
                    files.add(path)
                    current = path
                }
            }
        }
        return files.toList()
    }

    private fun resolve(
        directory: Path,
        argument: String,
        home: String = Posts.home()
    ): Path? {
        val unquoted =
            if (argument.length > 1 && argument[0] in "\"'" && argument.last() == argument[0]) {
                argument.substring(1, argument.length - 1)
            } else {
                argument
            }
        return Posts.resolve(directory, unquoted, home)
    }
}

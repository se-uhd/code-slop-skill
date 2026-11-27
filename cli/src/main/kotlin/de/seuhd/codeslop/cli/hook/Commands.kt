package de.seuhd.codeslop.cli.hook

import java.nio.file.Files
import java.nio.file.Path

/** Finds the commits and the edited files of a tool call. */
object Commands {
    private const val ARGUMENT = """(?:"[^"]*"|'[^']*'|[^\s;&|()]+)"""
    private val gitCommit =
        Regex("""(?<![\w.-])git((?:\s+(?:-[Cc]\s+$ARGUMENT|-[-\w]+(?:=$ARGUMENT)?))*)\s+commit(?![\w-])""")
    private val directoryOption = Regex("""-C\s+($ARGUMENT)""")
    private val cd = Regex("""(?:^|[;&|(\n])\s*cd\s+($ARGUMENT)""")
    private val patchFile =
        Regex("""^\*\*\* (Add File|Update File|Delete File|Move to): (.+?)\s*$""", RegexOption.MULTILINE)

    /**
     * The directories in which [command] runs `git commit`: the working directory [cwd], changed by each `cd` before
     * the commit and by the `-C` options of git.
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

    /** The files that a tool call edited, as absolute paths. A file that a patch deletes is left out. */
    fun editedFiles(event: HookEvent): List<Path> =
        when (event.tool) {
            "apply_patch" -> patchFiles(event.command.orEmpty(), event.cwd)
            "edit", "write", "multiedit" -> listOfNotNull(event.file?.removePrefix("@")?.let { resolve(event.cwd, it) })
            else -> emptyList()
        }

    /** The files that a patch of Codex deletes or moves to another path, as absolute paths. */
    fun removedFiles(event: HookEvent): List<Path> {
        if (event.tool != "apply_patch") return emptyList()
        val files = linkedSetOf<Path>()
        var current: Path? = null
        for (match in patchFile.findAll(event.command.orEmpty())) {
            val path = resolve(event.cwd, match.groupValues[2]) ?: continue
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
        cwd: Path
    ): List<Path> {
        val files = linkedSetOf<Path>()
        var current: Path? = null
        for (match in patchFile.findAll(patch)) {
            val path = resolve(cwd, match.groupValues[2]) ?: continue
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

    /** [argument] relative to [directory], or null when it is no valid path, such as with a NUL character. */
    private fun resolve(
        directory: Path,
        argument: String
    ): Path? {
        val unquoted =
            if (argument.length > 1 && argument[0] in "\"'" && argument.last() == argument[0]) {
                argument.substring(1, argument.length - 1)
            } else {
                argument
            }
        val home = System.getProperty("user.home")
        val expanded =
            when {
                unquoted == "~" -> home
                unquoted.startsWith("~/") -> home + unquoted.substring(1)
                else -> unquoted
            }
        return runCatching { directory.resolve(expanded).normalize() }.getOrNull()
    }
}

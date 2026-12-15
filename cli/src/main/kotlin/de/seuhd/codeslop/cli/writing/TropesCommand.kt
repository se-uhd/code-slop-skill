package de.seuhd.codeslop.cli.writing

import de.seuhd.codeslop.cli.Terminal
import de.seuhd.codeslop.cli.UsageException
import de.seuhd.codeslop.cli.check.CheckResult

/**
 * The subcommand `tropes`. It prints the trope catalog in UTF-8 on stdout, fetched from tropes.fyi through [tropes] or
 * read from the files that `--file` names, and prints [Tropes.describe] on stderr. It takes the same arguments as
 * `fetch_tropes.py`.
 */
class TropesCommand(
    private val tropes: Tropes = Tropes()
) {
    /** Prints the catalog and returns the exit code, which is 1 for a catalog that the checks refuse. */
    fun run(
        terminal: Terminal,
        args: List<String>
    ): Int {
        val files = files(args).map { terminal.workingDir.resolve(it) }
        val catalog = if (files.isEmpty()) tropes.fetch() else TropesText.read(files)
        return catalog.fold(
            onSuccess = { text ->
                terminal.out.write(text.toByteArray(Charsets.UTF_8))
                terminal.out.flush()
                terminal.err.println(Tropes.describe(text))
                CheckResult.EXIT_CLEAN
            },
            onFailure = { error ->
                terminal.err.println("error: ${error.message}")
                CheckResult.EXIT_FAILURE
            }
        )
    }

    private fun files(args: List<String>): List<String> {
        val files = mutableListOf<String>()
        var index = 0
        while (index < args.size) {
            val arg = args[index]
            val file =
                when {
                    arg == OPTION && index + 1 < args.size -> args[++index]
                    arg.startsWith("$OPTION=") -> arg.removePrefix("$OPTION=")
                    else -> throw UsageException("takes only $OPTION <file>, not $arg")
                }
            if (file.isEmpty()) throw UsageException("$OPTION needs a file name")
            files += file
            index++
        }
        return files
    }

    private companion object {
        const val OPTION = "--file"
    }
}

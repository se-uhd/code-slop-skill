package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.ShellOptions

// ADR-016 the size limit for files that the hook reads, such as scripts and the texts of posts, and the one rule for
// whether a shell runs a file as a script. The hook does not read a file over the limit
internal object ScriptFiles {
    const val MAX_FILE = 1L shl 20

    /** How a command runs a file: a shell runs it, or it runs by its path. */
    enum class Run { SHELL, PATH }

    // ADR-016 whether a shell runs the file that starts with text as a script. A shell that gets the file reads any
    // file, and a file that runs by its path needs a shell #! line or no #! line. As in bash, a file is binary when its
    // first 80 bytes have a null byte before the first line feed
    fun runs(
        text: String,
        run: Run
    ): Boolean {
        val line = text.lineSequence().first()
        val shebang = line.startsWith("#!")
        val shell = shebang && Languages.interpreter(line.substringBefore(NULL)) in ShellOptions.SHELLS
        val binary = NULL in line.take(BINARY_SAMPLE)
        return when (run) {
            Run.SHELL -> true
            Run.PATH -> if (shebang) shell else !binary
        }
    }

    private const val BINARY_SAMPLE = 80
    private const val NULL = '\u0000'
}

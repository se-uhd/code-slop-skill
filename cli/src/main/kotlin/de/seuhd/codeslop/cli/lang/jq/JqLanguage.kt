package de.seuhd.codeslop.cli.lang.jq

import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.lang.ProgramArguments
import de.seuhd.codeslop.cli.lang.StringForm
import de.seuhd.codeslop.cli.lang.Syntax

/**
 * jq: `#` comments, which go on in the next line after an odd number of backslashes, and strings in double quotes with
 * interpolations in `\(...)`, also over several lines. The first argument of a command of jq that is no option is its
 * filter, unless `-f` names the file of the filter. It has no test convention, and the tests of the shell run its
 * modules through `jq`.
 */
class JqLanguage : LanguageAdapter {
    override val id = "jq"
    override val extensions = setOf("jq")
    override val interpreters = listOf("jq")
    override val testedThrough = setOf("shell")
    override val syntax =
        Syntax.CLike(
            lineComments = listOf("#"),
            blockComment = null,
            nestedBlockComments = false,
            strings = listOf(StringForm("\"", multiLine = true, interpolation = "\\(" to ")")),
            continuedComments = true
        )
    override val programs =
        ProgramArguments(
            file = setOf("-f", "--from-file"),
            values =
                mapOf(
                    "--arg" to 2,
                    "--argjson" to 2,
                    "--slurpfile" to 2,
                    "--rawfile" to 2,
                    "-L" to 1,
                    "--library-path" to 1,
                    "--indent" to 1
                )
        )
}

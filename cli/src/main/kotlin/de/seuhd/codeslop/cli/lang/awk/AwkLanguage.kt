package de.seuhd.codeslop.cli.lang.awk

import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.lang.ProgramArguments
import de.seuhd.codeslop.cli.lang.StringForm
import de.seuhd.codeslop.cli.lang.Syntax

/**
 * awk: `#` comments, strings in double quotes, and regular expressions between slashes where an expression starts, such
 * as `/^p/` or `$0 ~ /#/`. The first argument of a command of awk that is no option is its program, unless `-f` names
 * the file of the program. It has no test convention.
 */
class AwkLanguage : LanguageAdapter {
    override val id = "awk"
    override val extensions = setOf("awk")
    override val interpreters = listOf("awk", "gawk", "mawk", "nawk")
    override val syntax =
        Syntax.CLike(
            lineComments = listOf("#"),
            blockComment = null,
            nestedBlockComments = false,
            strings = listOf(StringForm("\"")),
            regexLiterals = true
        )
    override val programs =
        ProgramArguments(
            file = setOf("-f", "--file"),
            values = mapOf("-F" to 1, "-v" to 1, "--field-separator" to 1, "--assign" to 1)
        )
}

package de.seuhd.codeslop.cli.lang.sed

import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.lang.ProgramArguments
import de.seuhd.codeslop.cli.lang.Syntax

/**
 * sed: a comment is a line that starts with `#`, because a `#` after a command can be part of a pattern, such as
 * `s/#//g`. The program of a command of sed is the value of each `-e`, or else its first argument that is no option,
 * unless `-f` names the file of the program. It has no test convention.
 */
class SedLanguage : LanguageAdapter {
    override val id = "sed"
    override val extensions = setOf("sed")
    override val interpreters = listOf("sed", "gsed")
    override val syntax =
        Syntax.CLike(
            lineComments = listOf("#"),
            blockComment = null,
            nestedBlockComments = false,
            strings = emptyList(),
            lineStartComments = true
        )
    override val programs =
        ProgramArguments(
            program = setOf("-e", "--expression"),
            file = setOf("-f", "--file"),
            values = mapOf("-l" to 1, "--line-length" to 1),
            attached = setOf("-i")
        )
}

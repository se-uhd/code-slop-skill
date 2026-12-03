package de.seuhd.codeslop.cli.lang.perl

import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.lang.ProgramArguments
import de.seuhd.codeslop.cli.lang.StringForm
import de.seuhd.codeslop.cli.lang.Syntax

/**
 * Perl: a comment is a line that starts with `#`, because a `#` after code can be part of `$#array` or the delimiter of
 * a pattern, such as `s#a#b#`. Strings in quotes can span lines. The program of a command of perl is the value of `-e`
 * or `-E`, and without one the program is a file or stdin. It has no test convention.
 */
class PerlLanguage : LanguageAdapter {
    override val id = "perl"
    override val names = listOf("Perl")
    override val extensions = setOf("pl", "pm")
    override val interpreters = listOf("perl")
    override val syntax =
        Syntax.CLike(
            lineComments = listOf("#"),
            blockComment = null,
            nestedBlockComments = false,
            strings = listOf(StringForm("\"", multiLine = true), StringForm("'", multiLine = true)),
            lineStartComments = true
        )
    override val programs =
        ProgramArguments(
            program = setOf("-e", "-E"),
            attached = setOf("-0", "-l", "-i", "-I", "-M", "-m", "-x", "-C", "-d", "-D"),
            first = false
        )
}

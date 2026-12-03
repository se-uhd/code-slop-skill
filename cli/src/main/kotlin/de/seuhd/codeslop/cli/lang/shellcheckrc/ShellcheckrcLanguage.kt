package de.seuhd.codeslop.cli.lang.shellcheckrc

import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.lang.StringForm
import de.seuhd.codeslop.cli.lang.Syntax

/**
 * The rc file of ShellCheck, `.shellcheckrc` or `shellcheckrc`: a `#` outside a quoted value opens a comment to the end
 * of the line, as ShellCheck 0.11.0 reads it. It has no test convention.
 */
class ShellcheckrcLanguage : LanguageAdapter {
    override val id = "shellcheckrc"
    override val extensions = emptySet<String>()
    override val fileNames = listOf(".shellcheckrc", "shellcheckrc")
    override val syntax =
        Syntax.CLike(
            lineComments = listOf("#"),
            blockComment = null,
            nestedBlockComments = false,
            strings = listOf(StringForm("\"", escapes = false), StringForm("'", escapes = false))
        )
}

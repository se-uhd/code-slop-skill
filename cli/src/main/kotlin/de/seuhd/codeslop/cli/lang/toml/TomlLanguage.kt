package de.seuhd.codeslop.cli.lang.toml

import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.lang.StringForm
import de.seuhd.codeslop.cli.lang.Syntax

/**
 * TOML: a `#` outside a string opens a comment to the end of the line. A basic string in double quotes has escapes, a
 * literal string in single quotes has none, and both span lines in three quotes. It has no test convention.
 */
class TomlLanguage : LanguageAdapter {
    override val id = "toml"
    override val extensions = setOf("toml")
    override val syntax =
        Syntax.CLike(
            lineComments = listOf("#"),
            blockComment = null,
            nestedBlockComments = false,
            strings =
                listOf(
                    StringForm("\"\"\"", multiLine = true, lastOfRun = true),
                    StringForm("'''", escapes = false, multiLine = true, lastOfRun = true),
                    StringForm("\""),
                    StringForm("'", escapes = false)
                )
        )
}

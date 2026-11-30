package de.seuhd.codeslop.cli.lang.applescript

import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.lang.StringForm
import de.seuhd.codeslop.cli.lang.Syntax

/** AppleScript: `--` and `#` line comments and nested `(* *)` block comments. It has no test convention. */
class AppleScriptLanguage : LanguageAdapter {
    override val id = "applescript"
    override val names = listOf("AppleScript")
    override val extensions = setOf("applescript")
    override val interpreters = listOf("osascript")
    override val testPatterns = emptyList<Regex>()
    override val syntax =
        Syntax.CLike(
            lineComments = listOf("--", "#"),
            blockComment = "(*" to "*)",
            nestedBlockComments = true,
            strings = listOf(StringForm("\""))
        )
}

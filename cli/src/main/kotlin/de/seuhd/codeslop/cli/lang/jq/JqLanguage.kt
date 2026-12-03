package de.seuhd.codeslop.cli.lang.jq

import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.lang.StringForm
import de.seuhd.codeslop.cli.lang.Syntax

/**
 * jq: `#` comments, which go on in the next line after an odd number of backslashes, and strings in double quotes with
 * interpolations in `\(...)`, also over several lines. It has no test convention, and the tests of the shell run its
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
}

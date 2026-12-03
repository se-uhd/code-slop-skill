package de.seuhd.codeslop.cli.lang.systemd

import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.lang.Syntax

/**
 * The unit files of systemd, by the suffixes of the unit types: a line that starts with `#` or `;` is a comment, and a
 * value holds no comment and no string literal. It has no test convention.
 */
class SystemdLanguage : LanguageAdapter {
    override val id = "systemd"
    override val extensions =
        setOf("service", "socket", "device", "mount", "automount", "swap", "target", "path", "timer", "slice", "scope")
    override val testPatterns = emptyList<Regex>()
    override val syntax =
        Syntax.CLike(
            lineComments = listOf("#", ";"),
            blockComment = null,
            nestedBlockComments = false,
            strings = emptyList(),
            lineStartComments = true
        )
}

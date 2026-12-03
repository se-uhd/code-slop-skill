package de.seuhd.codeslop.cli.lang.newsyslog

import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.lang.Syntax

/**
 * The configuration of newsyslog, `newsyslog.conf` or a file in `newsyslog.d`: a `#` opens a comment to the end of the
 * line unless a backslash precedes it, as the manual newsyslog.conf(5) says. It has no test convention.
 */
class NewsyslogLanguage : LanguageAdapter {
    override val id = "newsyslog"
    override val names = listOf("newsyslog", "newsyslog.conf")
    override val extensions = emptySet<String>()
    override val fileNames = listOf("newsyslog.conf", "**/newsyslog.d/*.conf")
    override val syntax =
        Syntax.CLike(
            lineComments = listOf("#"),
            blockComment = null,
            nestedBlockComments = false,
            strings = emptyList(),
            escapedComments = true
        )
}

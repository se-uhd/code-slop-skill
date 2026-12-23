package de.seuhd.codeslop.cli.checks

import de.seuhd.codeslop.cli.check.Check

/**
 * The checks that the command line offers as commands: [markdown] and [comments]. `check-files` and
 * `check-changed-files` run both.
 */
object Checks {
    val markdown: Check = MarkdownCheck()
    val comments: Check = CommentCheck()

    val all: List<Check>
        get() = listOf(markdown, comments)
}

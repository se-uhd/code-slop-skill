package de.seuhd.codeslop.cli.checks

import de.seuhd.codeslop.cli.check.Check

/** The checks that the command line offers as subcommands and that the hook dispatcher runs, by name. */
object Checks {
    val commit: Check = CommitCheck()
    val markdown: Check = MarkdownCheck()
    val comments: Check = CommentCheck()
    val messages: Check = MessageCheck()

    val all: List<Check> = listOf(commit, markdown, comments, messages)

    fun byName(name: String): Check? = all.firstOrNull { it.name == name }
}

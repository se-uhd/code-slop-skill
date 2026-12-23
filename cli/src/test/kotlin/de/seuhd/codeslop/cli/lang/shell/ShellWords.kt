package de.seuhd.codeslop.cli.lang.shell

import de.seuhd.codeslop.cli.lang.SourceFile

/** The word [text] as the argument of a command in the syntax tree of shfmt. */
fun shellWord(text: String): ShellWord =
    SourceFile("x.sh", ShellLanguage(), "echo $text\n")
        .shellTree.commands
        .first()
        .arguments
        .single()

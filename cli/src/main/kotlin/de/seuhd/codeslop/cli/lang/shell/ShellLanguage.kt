package de.seuhd.codeslop.cli.lang.shell

import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.lang.Syntax

/** POSIX shell, Bash, and bats: `.bats` files and shell scripts named like tests. */
class ShellLanguage : LanguageAdapter {
    override val id = "shell"
    override val names = listOf("Bash", "Zsh", "POSIX shell")
    override val extensions = setOf("sh", "bash", "bats")
    override val interpreters = listOf("sh", "bash", "zsh")
    override val testPatterns = listOf(Regex("\\.bats$"), Regex("(^|/)test_[^/]*\\.sh$"), Regex("_test\\.sh$"))
    override val exampleTestPath = "example.bats"
    override val syntax = Syntax.Shell
}

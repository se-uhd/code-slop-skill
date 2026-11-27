package de.seuhd.codeslop.cli.lang

/** The blocks of a source file, found by its brackets or, in shell, by its keywords. */
object Blocks {
    private val loopHead = Regex("""^\s*(?:\}\s*)?(?:for|while|do|repeat|until|loop)\b""")
    private val shellOpen = Regex("""(?:^|[;\s])do\s*$|(?:^|[;\s])do\s""")
    private val shellClose = Regex("""(?:^|[;\s])done\b""")

    /** Whether [offset] lies in the body of a loop. */
    fun inLoop(
        file: SourceFile,
        offset: Int
    ): Boolean = if (file.language.syntax is Syntax.Shell) inShellLoop(file, offset) else inBracedLoop(file, offset)

    private fun inBracedLoop(
        file: SourceFile,
        offset: Int
    ): Boolean {
        val open = ArrayDeque<Int>()
        for (i in 0 until offset) {
            when (file.code[i]) {
                '{' -> open.addLast(i)
                '}' -> open.removeLastOrNull()
            }
        }
        return open.any { loopHead.containsMatchIn(file.codeLines[file.lineOf(it) - 1]) }
    }

    private fun inShellLoop(
        file: SourceFile,
        offset: Int
    ): Boolean {
        val line = file.lineOf(offset)
        val depth =
            file.codeLines.take(line).sumOf { code ->
                shellOpen.findAll(code).count() - shellClose.findAll(code).count()
            }
        return depth > 0
    }
}

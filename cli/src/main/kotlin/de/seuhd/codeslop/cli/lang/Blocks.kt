package de.seuhd.codeslop.cli.lang

/** The blocks of a source file, found by its brackets or, in shell, by its keywords. */
object Blocks {
    private val loopHead = Regex("""^\s*(?:\}\s*)?(?:for|while|do|repeat|until|loop)\b""")
    private val conditionHead = Regex("""^\s*(?:\}\s*)?(?:while|until|do)\b""")
    private val forHead = Regex("""^\s*(?:\}\s*)?for\b""")
    private val iterating = Regex("""^\s*for\b[^;]*(?:\bin\b|\bof\b|\brange\b)""")
    private val threeClauses = Regex("""^\s*for\b[^;]*;([^;]*);""")
    private val comparison = Regex("""^\s*[\w.]+\s*[<>]=?\s*[\w.()]+\s*$""")
    private val exit = Regex("""\b(?:break|return|exit|if)\b|&&|\|\|""")
    private val shellOpen = Regex("""(?:^|[;\s])do\s*$|(?:^|[;\s])do\s""")
    private val shellClose = Regex("""(?:^|[;\s])done\b""")

    /**
     * Whether [offset] lies in the body of a loop that waits for a condition: a loop with a condition, or a loop over a
     * count or a collection whose body can leave it, such as by `break` or `return` after a check.
     */
    fun inPollingLoop(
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
        return open.any { brace ->
            val head = file.codeLines[file.lineOf(brace) - 1]
            val close = file.closing(brace).takeIf { it >= 0 } ?: file.code.length
            loopHead.containsMatchIn(head) && polls(head, file.code.substring(brace, close))
        }
    }

    private fun inShellLoop(
        file: SourceFile,
        offset: Int
    ): Boolean {
        val line = file.lineOf(offset)
        val open = ArrayDeque<Int>()
        file.codeLines.take(line).forEachIndexed { index, code ->
            repeat(shellOpen.findAll(code).count()) { open.addLast(index) }
            repeat(shellClose.findAll(code).count()) { open.removeLastOrNull() }
        }
        return open.any { start ->
            val body = file.codeLines.drop(start).takeWhileInclusive { !shellClose.containsMatchIn(it) }
            polls(file.codeLines[start], body.joinToString("\n"))
        }
    }

    private fun polls(
        head: String,
        body: String
    ): Boolean = !counts(head) || exit.containsMatchIn(body)

    /** Whether a loop runs a number of times, as a `repeat` or a `for` over a range or up to a count does. */
    private fun counts(head: String): Boolean {
        val middle = threeClauses.find(head)?.groupValues?.get(1)
        return when {
            conditionHead.containsMatchIn(head) -> false
            iterating.containsMatchIn(head) -> true
            middle != null -> comparison.matches(middle)
            else -> !forHead.containsMatchIn(head)
        }
    }

    private fun List<String>.takeWhileInclusive(predicate: (String) -> Boolean): List<String> {
        val end = indexOfFirst { !predicate(it) }
        return if (end < 0) this else take(end + 1)
    }
}

package de.seuhd.codeslop.cli.lang

/**
 * The loops of a source file, found once per file. A polling loop waits for a condition, as a `while` or `until` loop
 * does, or a loop with clauses whose condition calls a function. A Go `for` without a range and without clauses polls,
 * and so does any loop whose body leaves it with `break` or `return`. A loop over a collection or a count, such as the
 * cases of a table-driven test, polls nothing.
 */
class Loops(
    private val tokens: Tokens
) {
    private val loops: List<LoopFinder.Loop> = LoopFinder(tokens).find().sortedBy { it.range.first }
    private val innermost = IntArray(tokens.size) { -1 }

    init {
        loops.forEachIndexed { id, loop -> loop.range.forEach { if (it in innermost.indices) innermost[it] = id } }
    }

    /** Whether the innermost loop around [offset], with its header, is a polling loop. */
    fun polling(offset: Int): Boolean {
        val loop = innermost.getOrElse(tokens.indexAt(offset)) { -1 }
        return loop >= 0 && loops[loop].polling
    }
}

private class LoopFinder(
    private val tokens: Tokens
) {
    data class Loop(
        val range: IntRange,
        val polling: Boolean
    )

    private val bodies = LoopBodies(tokens)
    private val language = tokens.file.language.id

    fun find(): List<Loop> =
        tokens.indices.mapNotNull { index ->
            when (language) {
                "go" -> if (tokens.isWord(index, "for")) goFor(index) else null
                "shell" -> if (tokens.isWord(index, "for", "while", "until") && command(index)) shell(index) else null
                else -> braced(index)
            }
        }

    private fun braced(index: Int): Loop? {
        val token = tokens[index]
        val swift = language == "swift"
        val member = tokens.isSymbol(index - 1, ".")
        val doWhile = (token.isWord("do") && !swift) || (token.isWord("repeat") && swift)
        val lambda =
            (token.isWord("repeat") && !member) || (token.isWord("forEach", "forEachIndexed", "onEach") && member)
        return when {
            token.isWord("while") && !doWhileTail(index) -> conditional(index, polling = true, parenthesized = !swift)
            token.isWord("for") -> conditional(index, polling = false, parenthesized = !swift)
            doWhile -> bodies.body(index + 1)?.let { Loop(index..it.last, true) }
            lambda -> lambda(index)
            else -> null
        }
    }

    private fun conditional(
        index: Int,
        polling: Boolean,
        parenthesized: Boolean
    ): Loop? {
        val open = if (tokens.isWord(index + 1, "await")) index + 2 else index + 1
        val headerEnd =
            when {
                !parenthesized -> bodies.bodyBrace(open)?.minus(1)
                tokens.isSymbol(open, "(") -> tokens.partner(open).takeIf { it > open }
                else -> null
            }
        val body = headerEnd?.let { bodies.body(it + 1) }
        return if (headerEnd == null || body == null) {
            null
        } else {
            Loop(index..body.last, polling || bodies.clauses(open..headerEnd) || bodies.exits(body))
        }
    }

    private fun lambda(index: Int): Loop? {
        val link = Chain.at(tokens, index)?.links?.first()
        val open = link?.lambda ?: link?.calls?.lastOrNull()
        return open?.let { Loop(index..tokens.partner(it), bodies.exits(it..tokens.partner(it))) }
    }

    private fun goFor(index: Int): Loop? {
        val open = bodies.bodyBrace(index + 1) ?: return null
        val header = (index + 1) until open
        val body = open..tokens.partner(open)
        val ranges = header.any { tokens.isWord(it, "range") }
        val clauses = header.any { tokens.isSymbol(it, ";") }
        return Loop(index..body.last, (!ranges && !clauses) || bodies.clauses(header) || bodies.exits(body))
    }

    private fun shell(index: Int): Loop? {
        var depth = 0
        var open = -1
        var loop: Loop? = null
        var position = index + 1
        while (loop == null && position < tokens.size) {
            if (command(position) && tokens.isWord(position, "do") && depth++ == 0) open = position
            if (command(position) && tokens.isWord(position, "done") && --depth == 0) {
                loop = Loop(index..position, !tokens.isWord(index, "for") || bodies.exits(open..position))
            }
            position++
        }
        return loop
    }

    /** Whether the shell word at [index] is the first word of a command. */
    private fun command(index: Int): Boolean =
        index == 0 || tokens.line(index - 1) != tokens.line(index) || tokens[index - 1].text in SHELL_SEPARATORS

    private fun doWhileTail(index: Int): Boolean {
        val close = index - 1
        val open = tokens.partner(close)
        return tokens.isSymbol(close, "}") && open > 0 && tokens.isWord(open - 1, "do", "repeat")
    }

    private companion object {
        private val SHELL_SEPARATORS = setOf(";", "&&", "||", "|", "&", "then", "do", "else", "{", "(")
    }
}

/** The headers and bodies of loops. */
private class LoopBodies(
    private val tokens: Tokens
) {
    /** The body in braces at [open], or the rest of the line at [open] for a loop without braces. */
    fun body(open: Int): IntRange? =
        when {
            open >= tokens.size -> null
            tokens.isSymbol(open, "{") -> tokens.partner(open).takeIf { it > open }?.let { open..it }
            else -> open..lineEnd(open)
        }

    private fun lineEnd(open: Int): Int {
        var end = open
        while (end + 1 < tokens.size && tokens.line(end + 1) == tokens.line(open)) {
            end = if (tokens.partner(end) > end) tokens.partner(end) else end + 1
        }
        return end
    }

    /** The brace that opens the body of a loop without parentheses, after a header that may hold composite literals. */
    fun bodyBrace(from: Int): Int? {
        var index = from
        var brace: Int? = null
        while (brace == null && index < tokens.size) {
            val close = tokens.partner(index)
            val opens = tokens.isSymbol(index, "{")
            when {
                opens && (close < 0 || !tokens.isSymbol(close + 1, "{")) -> {
                    brace =
                        index.takeIf { close > index } ?: tokens.size
                }

                close > index -> {
                    index = close + 1
                }

                else -> {
                    index++
                }
            }
        }
        return brace?.takeIf { it < tokens.size }
    }

    /**
     * Whether [header] has the clauses `init; condition; post` with a condition that waits: an empty one, or one that
     * calls a function or negates, such as `!done()`, unlike a counter such as `i < 3`.
     */
    fun clauses(header: IntRange): Boolean {
        val separators = header.filter { tokens.isSymbol(it, ";") && depth(header.first, it) == 0 }
        val condition = if (separators.size == 2) (separators[0] + 1) until separators[1] else null
        return condition != null &&
            (condition.isEmpty() || condition.any { tokens.isSymbol(it, "(") || tokens.isSymbol(it, "!") })
    }

    /** The number of brackets that are open at [index], counted from the token after [from]. */
    private fun depth(
        from: Int,
        index: Int
    ): Int = (from + 1 until index).count { tokens.partner(it) > index && tokens[it].text in OPENING }

    /** Whether [body] leaves the loop with `break` or `return`, outside the functions that it declares. */
    fun exits(body: IntRange): Boolean {
        var index = body.first
        var exits = false
        while (!exits && index <= body.last) {
            val token = tokens[index]
            if (token.isSymbol("{") && function(index)) index = maxOf(tokens.partner(index), index)
            exits = token.isWord("break", "exit") || (token.isWord("return") && !tokens.isSymbol(index + 1, "@"))
            index++
        }
        return exits
    }

    /** Whether the brace at [open] starts the body of a nested function literal. */
    private fun function(open: Int): Boolean {
        val parameters = if (tokens.isSymbol(open - 1, ")")) tokens.partner(open - 1) else -1
        return tokens.isSymbol(open - 1, "=>") ||
            (
                parameters > 0 &&
                    (tokens.isWord(parameters - 1, "func", "function") || tokens.isWord(parameters - 2, "function"))
            )
    }

    private companion object {
        private val OPENING = setOf("(", "[", "{")
    }
}

package de.seuhd.codeslop.cli.lang

/**
 * The loops of a source file, found once per file. A polling loop waits for a condition. Such a loop is a `while` or
 * `until` loop, a loop with clauses whose condition waits ([LoopClauses.polling]), or a Go `for` without a range and
 * without clauses. Any loop whose body leaves it with `break` or `return` polls as well. A loop over a collection or a
 * count, such as the cases of a table-driven test, does not poll. Neither does a loop that runs once, such as a `do`
 * loop with the condition `false` or a body that ends each pass with a `break` or `return`.
 */
class Loops(
    private val tokens: Tokens
) {
    private val loops: List<LoopFinder.Loop> = LoopFinder(tokens).find().sortedBy { it.range.first }
    private val innermost = IntArray(tokens.size) { -1 }
    private val repeated = BooleanArray(tokens.size)

    init {
        loops.forEachIndexed { id, loop ->
            loop.range.filter { it in innermost.indices }.forEach {
                innermost[it] = id
                repeated[it] = repeated[it] || !loop.once
            }
        }
    }

    /** Whether the innermost loop around [offset], with its header, is a polling loop. */
    fun polling(offset: Int): Boolean {
        val loop = innermost.getOrElse(tokens.indexAt(offset)) { -1 }
        return loop >= 0 && loops[loop].polling
    }

    /**
     * Whether a loop that can run twice or more, with its header, encloses [offset]. A `do` loop with the condition
     * `false` runs once. A loop whose body ends each pass with a `break` counts as a loop that can run twice.
     */
    fun repeats(offset: Int): Boolean = repeated.getOrElse(tokens.indexAt(offset)) { false }
}

private class LoopFinder(
    private val tokens: Tokens
) {
    /** A loop in [range]. [once] marks a `do` loop with the condition `false`, which runs once. */
    data class Loop(
        val range: IntRange,
        val polling: Boolean,
        val once: Boolean = false
    )

    private val bodies = LoopBodies(tokens)
    private val clauses = LoopClauses(tokens)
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
        return when {
            member -> if (token.isWord("forEach", "forEachIndexed", "onEach")) lambda(index) else null
            token.isWord("while") && !doWhileTail(index) -> conditional(index, polling = true, parenthesized = !swift)
            token.isWord("for") -> conditional(index, polling = false, parenthesized = !swift)
            token.isWord(if (swift) "repeat" else "do") -> doLoop(index)
            token.isWord("repeat") -> lambda(index)
            else -> null
        }
    }

    private fun doLoop(index: Int): Loop? =
        bodies.body(index + 1)?.let {
            val once = falseTail(it.last)
            Loop(index..it.last, !bodies.once(it) && !once, once)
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
            Loop(
                index..body.last,
                (polling || clauses.polling(open..headerEnd) || bodies.exits(body)) && !bodies.once(body)
            )
        }
    }

    private fun lambda(index: Int): Loop? {
        val link = Chain.at(tokens, index)?.links?.first()
        val open = link?.lambda ?: link?.calls?.lastOrNull()
        return open?.let {
            val body = it..tokens.partner(it)
            Loop(index..body.last, bodies.exits(body) && !bodies.once(body))
        }
    }

    private fun goFor(index: Int): Loop? {
        val open = bodies.bodyBrace(index + 1) ?: return null
        val header = (index + 1) until open
        val body = open..tokens.partner(open)
        val ranges = header.any { tokens.isWord(it, "range") }
        val separated = header.any { tokens.isSymbol(it, ";") }
        val polls = (!ranges && !separated) || clauses.polling(header) || bodies.exits(body)
        return Loop(index..body.last, polls && !bodies.once(body))
    }

    private fun shell(index: Int): Loop? {
        var depth = 0
        var open = -1
        var loop: Loop? = null
        var position = index + 1
        while (loop == null && position < tokens.size) {
            if (command(position) && tokens.isWord(position, "do") && depth++ == 0) open = position
            if (command(position) && tokens.isWord(position, "done") && --depth == 0) {
                val polls = !tokens.isWord(index, "for") || clauses.arithmetic(index) || bodies.exits(open..position)
                loop = Loop(index..position, polls && !bodies.shellOnce(open..position))
            }
            position++
        }
        return loop
    }

    private fun command(index: Int): Boolean =
        index == 0 || tokens.line(index - 1) != tokens.line(index) || tokens[index - 1].text in SHELL_SEPARATORS

    private fun falseTail(close: Int): Boolean {
        val condition = if (tokens.isSymbol(close + 2, "(")) close + 3 else close + 2
        return tokens.isWord(close + 1, "while") && tokens.isWord(condition, "false")
    }

    private fun doWhileTail(index: Int): Boolean {
        val close = index - 1
        val open = tokens.partner(close)
        return tokens.isSymbol(close, "}") && open > 0 && tokens.isWord(open - 1, "do", "repeat")
    }

    private companion object {
        private val SHELL_SEPARATORS = setOf(";", "&&", "||", "|", "&", "then", "do", "else", "{", "(")
    }
}

private class LoopBodies(
    private val tokens: Tokens
) {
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

    /**
     * Whether the braced [body] ends each pass with a `break` or `return` that no condition guards, so that it runs at
     * most once. A `continue` anywhere in it can start another pass.
     */
    fun once(body: IntRange): Boolean {
        if (!tokens.isSymbol(body.first, "{") || body.any { tokens.isWord(it, "continue") }) return false
        var index = body.first + 1
        var previous = body.first
        var once = false
        while (!once && index < body.last) {
            once = tokens.isWord(index, "break", "return") && !tokens.isSymbol(index + 1, "@") && unguarded(previous)
            previous = maxOf(index, tokens.partner(index))
            index = previous + 1
        }
        return once
    }

    private fun unguarded(previous: Int): Boolean {
        val token = tokens[previous]
        val condition =
            token.isSymbol(")") && tokens.isWord(tokens.partner(previous) - 1, "if", "while", "for", "catch", "when")
        return token.isSymbol("{") || token.isSymbol(";") ||
            (!condition && token.text !in GUARDS && tokens.line(previous) != tokens.line(previous + 1))
    }

    /** Whether the shell loop from `do` to `done` in [body] ends each pass with a `break` that no condition guards. */
    fun shellOnce(body: IntRange): Boolean {
        if (body.any { tokens.isWord(it, "continue") }) return false
        var depth = 0
        var once = false
        for (index in (body.first + 1) until body.last) {
            val token = tokens[index]
            val start = command(index)
            val partner = tokens.partner(index)
            when {
                start && token.isWord("if", "case", "do", "select") -> depth++
                start && token.isWord("fi", "esac", "done") -> depth--
                partner > index -> depth++
                partner in 0 until index -> depth--
            }
            if (depth == 0 && start && token.isWord("break", "exit", "return")) once = true
        }
        return once
    }

    private fun command(index: Int): Boolean =
        tokens.line(index - 1) != tokens.line(index) || tokens[index - 1].text in setOf(";", "do", "then", "else")

    private fun function(open: Int): Boolean {
        val parameters = if (tokens.isSymbol(open - 1, ")")) tokens.partner(open - 1) else -1
        return tokens.isSymbol(open - 1, "=>") ||
            (
                parameters > 0 &&
                    (tokens.isWord(parameters - 1, "func", "function") || tokens.isWord(parameters - 2, "function"))
            )
    }

    private companion object {
        private val GUARDS = setOf("else", "->", "?:", "&&", "||", "=", "=>", "do", "?", ":")
    }
}

private class LoopClauses(
    private val tokens: Tokens
) {
    /**
     * Whether the loop with the clauses in [header], in parentheses or without, polls. It polls when its condition is
     * empty, negates, or calls a function, or when an operand of `&&` or `||` at its top level does not read a variable
     * of the first clause.
     */
    fun polling(header: IntRange): Boolean {
        val inside = if (tokens.partner(header.first) == header.last) (header.first + 1) until header.last else header
        val separators = inside.filter { tokens.isSymbol(it, ";") && top(inside, it) }
        val condition = if (separators.size == 2) (separators[0] + 1) until separators[1] else null
        return condition != null &&
            (
                condition.isEmpty() || condition.any { tokens.isSymbol(it, "(") || tokens.isSymbol(it, "!") } ||
                    waits(declared(inside.first until separators[0]), condition)
            )
    }

    /** Whether the shell `for` at [keyword] has arithmetic clauses, as in `for ((i = 0; i < n; i++))`, that poll. */
    fun arithmetic(keyword: Int): Boolean =
        tokens.isSymbol(keyword + 1, "(") && tokens.isSymbol(keyword + 2, "(") &&
            polling((keyword + 2)..tokens.partner(keyword + 2))

    private fun waits(
        names: Set<String>,
        condition: IntRange
    ): Boolean {
        val operators =
            condition.filter { (tokens.isSymbol(it, "&&") || tokens.isSymbol(it, "||")) && top(condition, it) }
        val bounds =
            buildList {
                add(condition.first - 1)
                addAll(operators)
                add(condition.last + 1)
            }
        val operands = bounds.zipWithNext { before, after -> (before + 1) until after }
        return operators.isNotEmpty() && operands.any { operand -> operand.none { reads(it, names) } }
    }

    private fun declared(clause: IntRange): Set<String> {
        val names = mutableSetOf<String>()
        val targets = mutableListOf<String>()
        var assigned = false
        for (index in clause.filter { top(clause, it) }) {
            val token = tokens[index]
            when {
                token.isSymbol("=") || token.isSymbol(":=") -> {
                    names += targets
                    assigned = true
                }

                token.isSymbol(",") -> {
                    assigned = false
                }

                token.kind == Token.Kind.WORD && !assigned -> {
                    targets += name(index)
                }
            }
        }
        return names
    }

    private fun reads(
        index: Int,
        names: Set<String>
    ): Boolean =
        tokens[index].kind == Token.Kind.WORD && name(index) in names &&
            !tokens.isSymbol(index - 1, ".") && !tokens.isSymbol(index - 1, "?.")

    private fun name(index: Int): String = tokens[index].text.removePrefix("$")

    private fun top(
        range: IntRange,
        index: Int
    ): Boolean = (range.first until index).none { tokens.partner(it) > index && tokens[it].text in OPENING }

    private companion object {
        private val OPENING = setOf("(", "[", "{")
    }
}

package de.seuhd.codeslop.cli.tests.detectors.typescript

import de.seuhd.codeslop.cli.lang.Chain
import de.seuhd.codeslop.cli.lang.Expressions
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Token
import de.seuhd.codeslop.cli.lang.Tokens

internal object Script {
    private val ROOTS = setOf("it", "test", "describe", "suite", "context", "specify", "bench")
    private val MODIFIERS = setOf("not", "resolves", "rejects")
    private val PROMISE = setOf("then", "catch", "finally")
    private val CHAI_TERMINALS =
        setOf(
            "true",
            "false",
            "null",
            "undefined",
            "ok",
            "empty",
            "exist",
            "NaN",
            "finite",
            "extensible",
            "sealed",
            "frozen"
        )

    fun chains(file: SourceFile): List<Chain> = file.calls.distinctBy { it.chain.start }.map { it.chain }

    fun root(
        file: SourceFile,
        chain: Chain
    ): String = file.imports.resolve(chain.links.first().name).substringAfterLast('.')

    fun tests(file: SourceFile): List<Chain> =
        chains(file).filter {
            root(file, it) in ROOTS &&
                it.links.any { link -> link.called }
        }

    data class Assertion(
        val chain: Chain,
        val entry: Int
    ) {
        val rest: List<Chain.Link> get() = chain.links.drop(entry + 1)

        val matchers: List<Chain.Link>
            get() =
                rest.filter { link ->
                    link.name !in MODIFIERS && link.name !in PROMISE && (link.called || link.name in CHAI_TERMINALS)
                }

        val negated: Boolean get() = rest.any { it.name == "not" }

        val asynchronous: Boolean get() =
            chain.links[entry].name == "poll" ||
                rest.any { it.name == "resolves" || it.name == "rejects" }

        val matcher: String? get() = rest.takeWhile { it.name !in PROMISE }.lastOrNull { it.called }?.name
    }

    fun assertions(file: SourceFile): List<Assertion> =
        chains(file).filter { root(file, it) == "expect" }.mapNotNull { chain ->
            val entry =
                when {
                    chain.links[0].called -> 0
                    chain.links.getOrNull(1)?.name in setOf("soft", "poll") && chain.links[1].called -> 1
                    else -> return@mapNotNull null
                }
            Assertion(chain, entry)
        }

    fun awaited(
        tokens: Tokens,
        start: Int
    ): Boolean = AwaitScan(tokens, start).run()

    fun constantlyTrue(
        tokens: Tokens,
        range: IntRange
    ): Boolean =
        Expressions.literal(tokens, range) && tokens[range.last].text !in setOf("false", "0", "null", "undefined", "")
}

private class AwaitScan(
    private val tokens: Tokens,
    start: Int
) {
    private var index = start - 1
    private var nested = false
    private var result: Boolean? = null

    fun run(): Boolean {
        while (result == null && index >= 0) {
            val token = tokens[index]
            val ended = !nested && tokens.line(index) != tokens.line(index + 1) && !continues(token, tokens[index + 1])
            result =
                when {
                    ended || token.isWord("void") -> false
                    token.kind == Token.Kind.SYMBOL -> symbol(token)
                    token.isWord("await", "return") -> !inForEach(tokens, index)
                    else -> null
                }
            index--
        }
        return result ?: false
    }

    private fun symbol(token: Token): Boolean? =
        when (token.text) {
            in CLOSING -> jump(tokens.partner(index))
            "," -> jump(enclosing(tokens, index)).also { nested = true }
            "(", "[" -> null.also { nested = true }
            "{", ";" -> false
            "=>" -> !inForEach(tokens, index)
            else -> null
        }

    private fun jump(target: Int): Boolean? {
        index = target
        return if (target < 0 || tokens.isSymbol(target, "{")) false else null
    }

    private fun continues(
        before: Token,
        after: Token
    ): Boolean =
        when {
            after.kind == Token.Kind.SYMBOL && after.text !in setOf("(", "[", "{", "!", "++", "--", "-", "+") -> true
            before.kind == Token.Kind.SYMBOL -> before.text !in ENDING_SYMBOLS
            else -> before.isWord(*CONTINUING_WORDS.toTypedArray())
        }

    private fun enclosing(
        tokens: Tokens,
        index: Int
    ): Int {
        var position = index - 1
        var open = -1
        while (open < 0 && position >= 0) {
            val token = tokens[position]
            when {
                token.kind != Token.Kind.SYMBOL -> {
                    position--
                }

                token.text in CLOSING -> {
                    position =
                        if (tokens.partner(position) < 0) -1 else tokens.partner(position) - 1
                }

                token.text in OPENING -> {
                    open = position
                }

                else -> {
                    position--
                }
            }
        }
        return open
    }

    private fun inForEach(
        tokens: Tokens,
        index: Int
    ): Boolean {
        val head = if (tokens.isSymbol(index, "=>")) index - 1 else functionHead(tokens, index) ?: -1
        var parameters = if (tokens.isSymbol(head, ")")) tokens.partner(head) else head
        if (tokens.isWord(parameters - 1, "function")) {
            parameters--
        } else if (tokens.getOrNull(parameters - 1)?.kind == Token.Kind.WORD &&
            tokens.isWord(parameters - 2, "function")
        ) {
            parameters -= 2
        }
        if (tokens.isWord(parameters - 1, "async")) parameters--
        val call = if (parameters > 0) enclosing(tokens, parameters) else -1
        return call > 0 && tokens.isSymbol(call, "(") && tokens.isWord(call - 1, "forEach")
    }

    private fun functionHead(
        tokens: Tokens,
        index: Int
    ): Int? {
        var open = enclosing(tokens, index)
        while (open >= 0 && !tokens.isSymbol(open, "{")) open = enclosing(tokens, open)
        return when {
            open < 1 -> null
            tokens.isSymbol(open - 1, "=>") -> open - 2
            else -> open - 1
        }
    }

    private companion object {
        private val CLOSING = setOf(")", "]", "}")
        private val OPENING = setOf("(", "[", "{")
        private val CONTINUING_WORDS =
            setOf("await", "return", "void", "typeof", "new", "in", "of", "instanceof", "yield", "async")
        private val ENDING_SYMBOLS = setOf(")", "]", "}", "++", "--", "!")
    }
}

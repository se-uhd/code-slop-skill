package de.seuhd.codeslop.cli.tests.detectors.typescript

import de.seuhd.codeslop.cli.lang.Chain
import de.seuhd.codeslop.cli.lang.Expressions
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Token
import de.seuhd.codeslop.cli.lang.Tokens
import de.seuhd.codeslop.cli.lang.enclosing
import de.seuhd.codeslop.cli.lang.enclosings
import de.seuhd.codeslop.cli.lang.pair
import de.seuhd.codeslop.cli.lang.word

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

    /** The chains of the calls of [file], each without a first link that names a namespace import, such as `vt`. */
    fun chains(file: SourceFile): List<Chain> =
        file.calls.distinctBy { it.chain.start }.map { call ->
            val chain = call.chain
            val first = chain.links.first()
            val namespace = chain.links.size > 1 && !first.called && file.imports.namespace(first.name)
            if (namespace) Chain(chain.tokens, chain.links.drop(1), chain.end) else chain
        }

    fun root(
        file: SourceFile,
        chain: Chain
    ): String = file.imports.resolve(chain.links.first().name).substringAfterLast('.')

    fun isTest(
        file: SourceFile,
        chain: Chain
    ): Boolean = root(file, chain) in ROOTS

    fun tests(file: SourceFile): List<Chain> = chains(file).filter { isTest(file, it) }

    /**
     * The calls `<context>.skip(...)` without a reason in the callbacks of the tests of [file], where the callback
     * takes the context of the test as its parameter at [position], such as `ctx` of Vitest or `testInfo` of
     * Playwright. A reason is a string that is not blank, and a skip with another value is left to a review.
     */
    fun contextSkips(
        file: SourceFile,
        position: Int
    ): List<Chain> {
        val tokens = file.tokens
        return tests(file).flatMap { test ->
            val callback = test.links.lastOrNull { it.calls.isNotEmpty() }?.let { test.arguments(it).lastOrNull() }
            val context = callback?.let { parameters(tokens, it).getOrNull(position) }
            if (callback == null || context == null) return@flatMap emptyList()
            callback
                .filter { tokens.isWord(it, context) && Chain.starts(tokens, it) }
                .mapNotNull { Chain.at(tokens, it) }
                .filter { chain ->
                    val skip = chain.links.getOrNull(1)?.takeIf { it.name == "skip" && it.calls.isNotEmpty() }
                    val arguments = skip?.let { chain.arguments(it) }
                    arguments != null && chain.links.size == 2 &&
                        arguments.all { it.count() == 1 && tokens[it.first].kind == Token.Kind.STRING } &&
                        arguments.all { tokens[it.first].text.isBlank() }
                }
        }
    }

    /**
     * The names of the parameters of the function in [range], such as `ctx` of `async (ctx) => {}`, with null for a
     * parameter that destructures, such as `{ page }`. A range that is no function has none.
     */
    fun parameters(
        tokens: Tokens,
        range: IntRange
    ): List<String?> {
        var start = range.first
        if (tokens.isWord(start, "async")) start++
        if (tokens.isWord(start, "function")) start += if (tokens.isSymbol(start + 1, "(")) 1 else 2
        val single = tokens.word(start)?.takeIf { tokens.isSymbol(start + 1, "=>") }
        val close = if (tokens.isSymbol(start, "(")) tokens.partner(start) else -1
        val function = close > start && tokens.getOrNull(close + 1)?.text in FUNCTION_BODY
        return when {
            single != null -> listOf(single)
            function -> tokens.arguments(start).map { parameter -> name(tokens, parameter) }
            else -> emptyList()
        }
    }

    /**
     * Whether the value of the expression that starts at [start] is used: awaited, returned, assigned, or passed on.
     * The value of an expression statement is not, so a promise that it holds is lost.
     */
    fun used(
        tokens: Tokens,
        start: Int
    ): Boolean {
        var index = start - 1
        var result: Boolean? = null
        while (result == null && index >= 0) {
            val token = tokens[index]
            val ended = tokens.line(index) != tokens.line(index + 1) && !continues(token, tokens[index + 1])
            val open = if (token.kind == Token.Kind.SYMBOL && token.text in CLOSING) tokens.pair(index)?.first else null
            result =
                when {
                    ended || token.isWord("void") -> false
                    token.kind == Token.Kind.SYMBOL -> usedBy(tokens, token, open)
                    else -> token.isWord(*USING_WORDS.toTypedArray()).takeIf { it }
                }
            if (result == null && open != null) index = open
            index--
        }
        return result ?: false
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
            in CLOSING -> jump(tokens.pair(index)?.first)
            "," -> jump(tokens.enclosing(index)).also { nested = true }
            "(", "[" -> null.also { nested = true }
            "{", ";" -> false
            "=>" -> !inForEach(tokens, index)
            else -> null
        }

    private fun jump(target: Int?): Boolean? =
        if (target == null || tokens.isSymbol(target, "{")) false else null.also { index = target }

    private fun inForEach(
        tokens: Tokens,
        index: Int
    ): Boolean {
        val head = if (tokens.isSymbol(index, "=>")) index - 1 else functionHead(tokens, index)
        val parameters = head?.let { if (tokens.isSymbol(it, ")")) tokens.pair(it)?.first else it }
        val call = parameters?.let { tokens.enclosing(it) }?.takeIf { tokens.isSymbol(it, "(") }
        val discarded = call != null && tokens.isWord(call - 1, "map", "flatMap") && !Script.used(tokens, call - 1)
        return call != null && (tokens.isWord(call - 1, "forEach") || discarded)
    }

    private fun functionHead(
        tokens: Tokens,
        index: Int
    ): Int? =
        tokens.enclosings(index).firstOrNull { tokens.isSymbol(it, "{") }?.let { open ->
            if (tokens.isSymbol(open - 1, "=>")) open - 2 else open - 1
        }
}

private fun name(
    tokens: Tokens,
    parameter: IntRange
): String? {
    val typed = parameter.count() == 1 || tokens.getOrNull(parameter.first + 1)?.text in setOf(":", "=", "?")
    return tokens.word(parameter.first)?.takeIf { typed }
}

private fun usedBy(
    tokens: Tokens,
    token: Token,
    open: Int?
): Boolean? =
    when {
        token.text in CLOSING -> if (open == null || tokens.isSymbol(open, "{")) false else null
        token.text in MEMBER -> null
        else -> token.text !in ENDING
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

private val CLOSING = setOf(")", "]", "}")
private val FUNCTION_BODY = setOf("=>", "{", ":")
private val MEMBER = setOf(".", "?.", "!")
private val ENDING = setOf("{", ";")
private val USING_WORDS = setOf("await", "return", "yield", "new", "typeof", "in", "of", "instanceof")
private val CONTINUING_WORDS =
    setOf("await", "return", "void", "typeof", "new", "in", "of", "instanceof", "yield", "async")
private val ENDING_SYMBOLS = setOf(")", "]", "}", "++", "--", "!")

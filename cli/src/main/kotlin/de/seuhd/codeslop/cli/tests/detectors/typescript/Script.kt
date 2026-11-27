package de.seuhd.codeslop.cli.tests.detectors.typescript

import de.seuhd.codeslop.cli.lang.Chain
import de.seuhd.codeslop.cli.lang.Expressions
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Token
import de.seuhd.codeslop.cli.lang.Tokens
import de.seuhd.codeslop.cli.lang.enclosing
import de.seuhd.codeslop.cli.lang.enclosings
import de.seuhd.codeslop.cli.lang.pair

/**
 * The tests and assertions of a TypeScript file as chains: `it.only.each(...)(...)`, `expect.soft(x).not.toBe(y)`.
 * A chain of a test starts at a name that the imports bind to `it`, `test`, or `describe`, under any alias.
 */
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

    /** The chains of [file], one per chain, in the order of the code. */
    fun chains(file: SourceFile): List<Chain> = file.calls.distinctBy { it.chain.start }.map { it.chain }

    /** The name that the first link of [chain] stands for, without its module, such as `test` for `base`. */
    fun root(
        file: SourceFile,
        chain: Chain
    ): String = file.imports.resolve(chain.links.first().name).substringAfterLast('.')

    fun tests(file: SourceFile): List<Chain> = chains(file).filter { root(file, it) in ROOTS }

    /** An assertion `expect(...)`, `expect.soft(...)`, or `expect.poll(...)`, with the link that takes the value. */
    data class Assertion(
        val chain: Chain,
        val entry: Int
    ) {
        val rest: List<Chain.Link> get() = chain.links.drop(entry + 1)

        /** The links that check something: called, or a property of Chai, and neither a modifier nor `then`. */
        val matchers: List<Chain.Link>
            get() =
                rest.filter { link ->
                    link.name !in MODIFIERS && link.name !in PROMISE && (link.called || link.name in CHAI_TERMINALS)
                }

        val negated: Boolean get() = rest.any { it.name == "not" }

        val asynchronous: Boolean get() =
            chain.links[entry].name == "poll" ||
                rest.any { it.name == "resolves" || it.name == "rejects" }

        /** The name of the last matcher before `then`, `catch`, or `finally`. */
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

    /** Whether the test awaits or returns the expression at [start], so that its failure reaches the test. */
    fun awaited(
        tokens: Tokens,
        start: Int
    ): Boolean = AwaitScan(tokens, start).run()

    /** Whether [range] is a constant that is true, such as `true` or `1`. */
    fun constantlyTrue(
        tokens: Tokens,
        range: IntRange
    ): Boolean =
        Expressions.literal(tokens, range) && tokens[range.last].text !in setOf("false", "0", "null", "undefined", "")
}

/** A walk back from an expression to the start of its statement, to find an `await`, `return`, or `=>` before it. */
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

    /** Moves to [target], and ends the walk at a block or at a bracket without its partner. */
    private fun jump(target: Int?): Boolean? =
        if (target == null || tokens.isSymbol(target, "{")) false else null.also { index = target }

    private fun continues(
        before: Token,
        after: Token
    ): Boolean =
        when {
            after.kind == Token.Kind.SYMBOL && after.text !in setOf("(", "[", "{", "!", "++", "--", "-", "+") -> true
            before.kind == Token.Kind.SYMBOL -> before.text !in ENDING_SYMBOLS
            else -> before.isWord(*CONTINUING_WORDS.toTypedArray())
        }

    /** Whether the function that holds the token at [index] is a callback of `forEach`, which drops its promise. */
    private fun inForEach(
        tokens: Tokens,
        index: Int
    ): Boolean {
        val head = if (tokens.isSymbol(index, "=>")) index - 1 else functionHead(tokens, index)
        val parameters = head?.let { if (tokens.isSymbol(it, ")")) tokens.pair(it)?.first else it }
        val call = parameters?.let { tokens.enclosing(it) }
        return call != null && tokens.isSymbol(call, "(") && tokens.isWord(call - 1, "forEach")
    }

    /** The last token of the parameters of the function whose body holds the token at [index], or null. */
    private fun functionHead(
        tokens: Tokens,
        index: Int
    ): Int? =
        tokens.enclosings(index).firstOrNull { tokens.isSymbol(it, "{") }?.let { open ->
            if (tokens.isSymbol(open - 1, "=>")) open - 2 else open - 1
        }

    private companion object {
        private val CLOSING = setOf(")", "]", "}")
        private val CONTINUING_WORDS =
            setOf("await", "return", "void", "typeof", "new", "in", "of", "instanceof", "yield", "async")
        private val ENDING_SYMBOLS = setOf(")", "]", "}", "++", "--", "!")
    }
}

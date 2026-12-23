package de.seuhd.codeslop.cli.tests.detectors.typescript

import de.seuhd.codeslop.cli.lang.Chain
import de.seuhd.codeslop.cli.lang.Expressions
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Token
import de.seuhd.codeslop.cli.lang.Tokens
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

    /** The call chains in [file], each without a first link that is a namespace import, such as `vt`. */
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
     * The calls `<context>.skip(...)` without a reason in the test callbacks of [file]. The callback takes the test
     * context as its parameter at [position], such as `ctx` in Vitest or `testInfo` in Playwright. A reason is a
     * non-blank string, and a skip with any other argument is left to a review.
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
     * The parameter names of the function in [range], such as `ctx` in `async (ctx) => {}`, with null for a
     * destructuring parameter such as `{ page }`. The list is empty if [range] is not a function.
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

    fun constantlyTrue(
        tokens: Tokens,
        range: IntRange
    ): Boolean =
        Expressions.literal(tokens, range) && tokens[range.last].text !in setOf("false", "0", "null", "undefined", "")
}

private fun name(
    tokens: Tokens,
    parameter: IntRange
): String? {
    val typed = parameter.count() == 1 || tokens.getOrNull(parameter.first + 1)?.text in setOf(":", "=", "?")
    return tokens.word(parameter.first)?.takeIf { typed }
}

private val CLOSING = setOf(")", "]", "}")
private val FUNCTION_BODY = setOf("=>", "{", ":")
private val ENDING_SYMBOLS = setOf(")", "]", "}", "++", "--", "!")

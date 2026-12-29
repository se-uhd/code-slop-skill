package de.seuhd.codeslop.cli.tests.detectors.typescript

import de.seuhd.codeslop.cli.lang.Chain
import de.seuhd.codeslop.cli.lang.Expressions
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Token
import de.seuhd.codeslop.cli.lang.Tokens
import de.seuhd.codeslop.cli.lang.size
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
    ): String = exported(file.imports.resolve(chain.links.first().name))

    // External: https://nodejs.org/api/test.html the default export of `node:test` is the function `test`

    /** The name that the module of the import [resolved] exports. */
    fun exported(resolved: String): String =
        if (resolved == "test.default") "test" else resolved.substringAfterLast('.')

    fun isTest(
        file: SourceFile,
        chain: Chain
    ): Boolean = root(file, chain) in ROOTS

    fun tests(file: SourceFile): List<Chain> = chains(file).filter { isTest(file, it) }

    /**
     * A call `<context>.skip(...)` with its [arguments]. A reason is a non-blank string, and a skip with any other
     * argument is left to a review, so it is neither [bare] nor [reasoned].
     */
    class ContextSkip(
        val chain: Chain,
        private val arguments: List<IntRange>
    ) {
        private val tokens = chain.tokens

        /** Whether the call has no argument or only a blank string. */
        val bare: Boolean
            get() =
                arguments.all { it.size == 1 && tokens[it.first].kind == Token.Kind.STRING } &&
                    arguments.all { tokens[it.first].text.isBlank() }

        /** Whether an argument of the call holds a non-blank string. */
        val reasoned: Boolean
            get() = tokens.literals.among(arguments.flatten()).any { tokens.literals.text(it).isNotBlank() }
    }

    /**
     * The calls `<context>.skip(...)` in the test callbacks of [file]. The callback takes the test context as its
     * parameter at [position], such as `ctx` in Vitest or `testInfo` in Playwright.
     */
    fun contextSkips(
        file: SourceFile,
        position: Int
    ): List<ContextSkip> {
        val tokens = file.tokens
        return tests(file).flatMap { test ->
            val callback = test.links.lastOrNull { it.calls.isNotEmpty() }?.let { test.arguments(it).lastOrNull() }
            val context = callback?.let { parameters(tokens, it).getOrNull(position) }
            if (callback == null || context == null) return@flatMap emptyList()
            callback
                .filter { tokens.isWord(it, context) && Chain.starts(tokens, it) }
                .mapNotNull { Chain.at(tokens, it) }
                .filter { chain -> chain.links.size == 2 }
                .mapNotNull { chain ->
                    val skip = chain.links[1].takeIf { it.name == "skip" && it.calls.isNotEmpty() }
                    skip?.let { ContextSkip(chain, chain.arguments(it)) }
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
    val typed = parameter.size == 1 || tokens.getOrNull(parameter.first + 1)?.text in setOf(":", "=", "?")
    return tokens.word(parameter.first)?.takeIf { typed }
}

private val FUNCTION_BODY = setOf("=>", "{", ":")

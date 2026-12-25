package de.seuhd.codeslop.cli.tests.detectors.kotlin

import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Token
import de.seuhd.codeslop.cli.lang.Tokens
import de.seuhd.codeslop.cli.lang.enclosing
import de.seuhd.codeslop.cli.lang.enclosings
import de.seuhd.codeslop.cli.lang.inside
import de.seuhd.codeslop.cli.lang.statementEnd
import de.seuhd.codeslop.cli.lang.word

internal object Locals {
    private val ADDING = arrayOf("add", "addAll", "put", "putAll")
    private const val CALL = 3

    /**
     * The tokens of each value that a local variable gets at [earlier]: in its declaration, as a `for` loop variable,
     * in a destructuring, and in an assignment, `+=`, or `add` after a declaration. [earlier] holds the indices of its
     * name in a function body before the token to read.
     */
    fun of(
        tokens: Tokens,
        earlier: List<Int>
    ): List<IntRange> {
        val declared = earlier.mapNotNull { destructuring(tokens, it) ?: declared(tokens, it) }
        return if (declared.isEmpty()) emptyList() else declared + changes(tokens, earlier)
    }

    /** The tokens of each value that an assignment, `+=`, or `add` at an index in [earlier] gives the name. */
    fun changes(
        tokens: Tokens,
        earlier: List<Int>
    ): List<IntRange> = earlier.filter { local(tokens, it) }.mapNotNull { changed(tokens, it) }

    private fun changed(
        tokens: Tokens,
        at: Int
    ): IntRange? =
        when {
            tokens.isSymbol(at + 1, "=") || tokens.isSymbol(at + 1, "+=") -> {
                (at + 2)..tokens.statementEnd(at)
            }

            tokens.isSymbol(at + 1, ".") && tokens.isWord(at + 2, *ADDING) && tokens.isSymbol(at + CALL, "(") -> {
                tokens.inside(at + CALL)
            }

            else -> {
                null
            }
        }

    private fun assigned(
        tokens: Tokens,
        from: Int,
        end: Int
    ): IntRange? =
        (from..end).firstOrNull { tokens.isSymbol(it, "=") || tokens.isWord(it, "by") }?.let { (it + 1)..end }

    private fun header(
        tokens: Tokens,
        open: Int
    ): IntRange? {
        val close = tokens.partner(open)
        val keyword = (open until close).firstOrNull { tokens.isWord(it, "in") && tokens.enclosing(it) == open }
        return keyword?.let { (it + 1) until close }
    }

    private fun declared(
        tokens: Tokens,
        at: Int
    ): IntRange? {
        val open = bracket(tokens, at)
        return when {
            tokens.isSymbol(at - 1, "(") && tokens.isWord(at - 2, "for") -> header(tokens, at - 1)
            !tokens.isWord(at - 1, "val", "var") -> null
            open == null -> assigned(tokens, at, tokens.statementEnd(at)) ?: IntRange.EMPTY
            tokens.isWord(open - 1, "when") -> assigned(tokens, at, tokens.partner(open) - 1)
            else -> null
        }
    }

    private fun bracket(
        tokens: Tokens,
        at: Int
    ): Int? = tokens.enclosing(at)?.takeIf { tokens.isSymbol(it, "(") || tokens.isSymbol(it, "[") }

    private fun destructuring(
        tokens: Tokens,
        at: Int
    ): IntRange? {
        val open = bracket(tokens, at) ?: return null
        val close = tokens.partner(open)
        val inside = tokens.isWord(at - 1, "val", "var") && tokens.isSymbol(close + 1, "=")
        return when {
            inside || tokens.isWord(open - 1, "val", "var") -> assigned(tokens, close, tokens.statementEnd(close))
            tokens.isSymbol(open - 1, "(") && tokens.isWord(open - 2, "for") -> header(tokens, open - 1)
            else -> null
        }
    }

    private fun local(
        tokens: Tokens,
        at: Int
    ): Boolean = !tokens.isSymbol(at - 1, ".") && tokens.enclosings(at).none { tokens.isSymbol(it, "(") }
}

internal class Lambdas(
    file: SourceFile
) {
    private val tokens = file.tokens
    private val calls = file.calls.filter { it.link.lambda != null }.associateBy { it.link.lambda!! }
    private val parameters = mutableMapOf<Int, Set<String>>()

    /**
     * The receiver and its dot before the call of the lambda around [at] that declares the parameter [name], also as
     * `it`, such as `orders.all().` in `orders.all().forEach { it }`. Empty without receiver, null without the lambda.
     */
    fun receiver(
        at: Int,
        name: String
    ): IntRange? {
        val call =
            tokens
                .enclosings(at)
                .mapNotNull { calls[it] }
                .firstOrNull { name in parameters.getOrPut(it.link.lambda!!) { parameters(it.link.lambda!!) } }
        return call?.let { it.chain.start until it.link.index }
    }

    private fun parameters(open: Int): Set<String> {
        val arrow =
            tokens.inside(open).firstOrNull {
                tokens.isSymbol(it, "->") && tokens.enclosings(it).firstOrNull { e -> tokens.isSymbol(e, "{") } == open
            }
        val head = arrow?.let { (open + 1) until it }
        val listed = head != null && head.all { tokens[it].kind == Token.Kind.WORD || tokens[it].text in PARAMETER }
        return if (listed) {
            head
                .filter { tokens.word(it) != null && !tokens.isSymbol(it - 1, ":") && !tokens.isSymbol(it - 1, ".") }
                .map { tokens[it].text }
                .toSet()
        } else {
            setOf("it")
        }
    }

    private companion object {
        private val PARAMETER = setOf(",", ":", "(", ")", "[", "]", ".", "<", ">", "?")
    }
}

internal class Values(
    file: SourceFile
) {
    private val tokens = file.tokens
    private val words = tokens.indices.filter { tokens.word(it) != null }.groupBy { tokens[it].text }
    private val lambdas by lazy { Lambdas(file) }

    private fun earlier(
        body: IntRange,
        name: String,
        at: Int
    ): List<Int> = words[name].orEmpty().filter { it in body && it < at }

    /**
     * The tokens of each value of the local variable [name] before the token at [at] in [body]. Without such a value,
     * and unless [called], the receiver of the lambda that declares the parameter [name].
     */
    fun of(
        body: IntRange,
        name: String,
        at: Int,
        called: Boolean
    ): List<IntRange> {
        val locals = Locals.of(tokens, earlier(body, name, at))
        return if (locals.isNotEmpty() || called) locals else listOfNotNull(lambdas.receiver(at, name))
    }

    /** The tokens of each value that an assignment, `+=`, or `add` gives the property [name] before [at] in [body]. */
    fun stored(
        body: IntRange,
        name: String,
        at: Int
    ): List<IntRange> = Locals.changes(tokens, earlier(body, name, at))
}

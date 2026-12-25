package de.seuhd.codeslop.cli.tests.detectors.kotlin

import de.seuhd.codeslop.cli.lang.Chain
import de.seuhd.codeslop.cli.lang.Tokens
import de.seuhd.codeslop.cli.lang.word
import java.util.TreeSet

internal class ScopeFunctions(
    private val tokens: Tokens
) {
    private val words = HashMap<String, TreeSet<Int>>()
    private val receivers = TreeSet<Int>()

    init {
        tokens.indices.forEach { index ->
            val word = tokens.word(index) ?: return@forEach
            if (!printed(index)) words.getOrPut(word, ::TreeSet) += index
            if (receiver(index, word)) receivers += index
        }
    }

    /**
     * Whether the lambda of [link] can use the value of the scope function: it has the parameter, or `it` when none is
     * named, other than in `println(it)`, or, for `run` and `apply`, `this`, a function reference, or a name without a
     * receiver that can be a member, also the type in `Array<Cart>`. Another argument always counts.
     */
    fun uses(link: Chain.Link): Boolean {
        val open = link.lambda ?: argument(link) ?: return true
        val close = tokens.partner(open)
        val typed = tokens.isSymbol(open + 2, ":") && !tokens.isWord(open + 1, "object")
        return when {
            link.name in WITH_RECEIVER -> (receivers.higher(open) ?: close) < close
            typed || tokens.isSymbol(open + 2, "->") -> names(tokens.word(open + 1), open + 1, close)
            else -> names("it", open, close)
        }
    }

    /** Whether a token between [from] and [to] is [word], other than in `println(word)`. */
    fun names(
        word: String?,
        from: Int,
        to: Int
    ): Boolean = (words[word]?.higher(from) ?: to) < to

    private fun argument(link: Chain.Link): Int? {
        val last = link.calls.lastOrNull()?.let { tokens.arguments(it).lastOrNull() } ?: return null
        val open = tokens.partner(last.last)
        val lambda = open == last.first || tokens.isSymbol(open - 1, "=") || tokens.isSymbol(open - 1, "@")
        return open.takeIf { lambda && tokens.isSymbol(it, "{") }
    }

    private fun printed(index: Int) =
        tokens.isWord(index - 2, "print", "println") && tokens.isSymbol(index - 1, "(") &&
            tokens.isSymbol(index + 1, ")")

    private fun receiver(
        index: Int,
        word: String
    ): Boolean {
        val called = tokens.getOrNull(index + 1)?.text in setOf("(", "{", "<") && word !in CONTROL
        val referenced = tokens.isSymbol(index - 1, "::") && word != "class"
        val member = called || word in CAUSES || Assertj.property(word)
        return word == "this" || referenced || (Chain.starts(tokens, index) && member)
    }

    companion object {
        private val WITH_RECEIVER = setOf("run", "apply")
        private val CAUSES = setOf("cause", "rootCause")
        private val CONTROL = setOf("if", "else", "when", "for", "while", "do", "try", "catch", "finally")
        val NAMES = WITH_RECEIVER + setOf("also", "let")
    }
}

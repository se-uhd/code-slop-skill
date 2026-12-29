package de.seuhd.codeslop.cli.tests.detectors.common

import de.seuhd.codeslop.cli.lang.Call
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Token
import de.seuhd.codeslop.cli.lang.enclosing
import de.seuhd.codeslop.cli.lang.enclosings
import de.seuhd.codeslop.cli.lang.statementBefore
import de.seuhd.codeslop.cli.lang.statementEnd

internal class BoundaryValues(
    private val file: SourceFile,
    private val reads: List<Int>,
    private val checks: Checks
) {
    private val tokens = file.tokens
    private val calls: Map<Int, Call> by lazy {
        file.calls
            .asReversed()
            .flatMap { call -> call.link.calls.map { it to call } }
            .toMap()
    }
    private val checking: List<Int> by lazy {
        file.calls
            .filter { checks.position(it) >= 0 }
            .map { it.link.index }
            .sorted()
    }

    /**
     * How the tests of a language check a value: with a call whose name [names] matches, and with [expectedFirst] with
     * the expected value as its first argument. With [operands], the right operand of `!=` or `==` is an expected value
     * too, as in `if got != want` of Go.
     */
    class Checks(
        private val names: Regex = Regex("""^(?:assert\w*|expect\w*|verify|fail|should\w*)$"""),
        val expectedFirst: Boolean = false,
        val operands: Boolean = false
    ) {
        /** The position of the first link of [call] that checks a value, or -1. */
        fun position(call: Call): Int =
            call.chain.links
                .asSequence()
                .take(call.position + 1)
                .indexOfFirst { names.matches(it.name) }
    }

    /**
     * Whether the reference from [start] to [end] is a boundary value: an arithmetic operand, a compared value, or an
     * argument of a call other than the expected value of a check. In a call statement, it counts only when a check
     * follows in its block before the next of [reads], the starts of all references in the order of the code.
     */
    fun boundary(
        start: Int,
        end: Int
    ): Boolean {
        val arithmetic = operator(start - 1) || operator(end + 1)
        val open = tokens.enclosing(start)
        val call = calls[open]
        return when {
            arithmetic || open == null || call == null || checks.position(call) >= 0 -> true
            (checks.operands && operand(open)) || expected(open) -> false
            action(call) -> checked(call, reads.getOrNull(reads.binarySearch(start) + 1) ?: tokens.size)
            else -> true
        }
    }

    private fun operator(index: Int): Boolean =
        tokens.getOrNull(index)?.takeIf { it.kind == Token.Kind.SYMBOL }?.text in ARITHMETIC

    private fun expected(open: Int): Boolean {
        val [call, around] =
            tokens.enclosings(open).firstNotNullOfOrNull { around ->
                calls[around]?.takeIf { checks.position(it) >= 0 }?.let { it to around }
            } ?: return false
        val head = checks.position(call)
        val arguments = tokens.arguments(around)
        val index = arguments.indexOfLast { it.first < open }
        val matcher = head < call.position && call.chain.links[head].called
        return matcher || (arguments.size > 1 && index == if (checks.expectedFirst) 0 else 1)
    }

    private fun operand(open: Int): Boolean =
        (sequenceOf(open) + tokens.enclosings(open))
            .takeWhile { tokens.isSymbol(it, "(") }
            .mapNotNull(calls::get)
            .any { tokens.isSymbol(it.chain.start - 1, "!=") || tokens.isSymbol(it.chain.start - 1, "==") }

    private fun action(call: Call): Boolean {
        val chain = call.chain
        val first = tokens.statementBefore(chain.start).last()
        val head = if (tokens.isWord(first, "await")) first + 1 else first
        return call.rest.isEmpty() && head == chain.start && tokens.statementEnd(first) == chain.end
    }

    private fun checked(
        call: Call,
        next: Int
    ): Boolean {
        val after = call.chain.end
        val block = tokens.enclosings(after).firstOrNull { tokens.isSymbol(it, "{") }
        val limit = minOf(block?.let(tokens::partner) ?: tokens.size, next)
        val following = -checking.binarySearch(after) - 1
        return checking.getOrNull(following)?.let { it < limit } == true
    }

    private companion object {
        private val ARITHMETIC = setOf("+", "-", "*", "/", "%")
    }
}

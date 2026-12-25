package de.seuhd.codeslop.cli.tests.detectors.common

import de.seuhd.codeslop.cli.lang.Call
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Token
import de.seuhd.codeslop.cli.lang.Tokens
import de.seuhd.codeslop.cli.lang.enclosing
import de.seuhd.codeslop.cli.lang.enclosings
import de.seuhd.codeslop.cli.lang.statementBefore
import de.seuhd.codeslop.cli.lang.statementEnd

internal object BoundaryValues {
    private val ARITHMETIC = setOf("+", "-", "*", "/", "%")
    private val CHECK = Regex("""^(?:assert\w*|expect\w*|verify|fail|should\w*)$""")

    /**
     * Whether the reference from [start] to [end] is a boundary value: an arithmetic operand, a compared value, or an
     * argument of a call other than the expected value of a check. In a call statement, it counts only when a check
     * follows in its block before the next of [reads]. [expectedFirst] marks an assertion that expects its value first.
     */
    fun boundary(
        file: SourceFile,
        start: Int,
        end: Int,
        reads: List<Int>,
        expectedFirst: Boolean
    ): Boolean {
        val tokens = file.tokens
        val arithmetic = operator(tokens, start - 1) || operator(tokens, end + 1)
        val open = tokens.enclosing(start)
        val call = open?.let { callAt(file, it) }
        return when {
            arithmetic || call == null || check(call) -> true
            expected(file, open, expectedFirst) -> false
            action(file, call) -> checked(file, call, reads.getOrNull(reads.indexOf(start) + 1) ?: tokens.size)
            else -> true
        }
    }

    private fun operator(
        tokens: Tokens,
        index: Int
    ): Boolean = tokens.getOrNull(index)?.takeIf { it.kind == Token.Kind.SYMBOL }?.text in ARITHMETIC

    private fun callAt(
        file: SourceFile,
        open: Int
    ): Call? = file.calls.firstOrNull { open in it.link.calls }

    private fun check(call: Call): Boolean =
        call.chain.links
            .asSequence()
            .take(call.position + 1)
            .any { CHECK.matches(it.name) }

    private fun expected(
        file: SourceFile,
        open: Int,
        expectedFirst: Boolean
    ): Boolean {
        val tokens = file.tokens
        val [call, around] =
            tokens.enclosings(open).firstNotNullOfOrNull { around ->
                callAt(file, around)?.takeIf(::check)?.let { it to around }
            } ?: return false
        val links = call.chain.links
        val head = links.asSequence().take(call.position + 1).indexOfFirst { CHECK.matches(it.name) }
        val arguments = tokens.arguments(around)
        val index = arguments.indexOfLast { it.first < open }
        val matcher = head < call.position && links[head].called
        return matcher || (arguments.size > 1 && index == if (expectedFirst) 0 else 1)
    }

    private fun action(
        file: SourceFile,
        call: Call
    ): Boolean {
        val tokens = file.tokens
        val chain = call.chain
        val first = tokens.statementBefore(chain.start).last()
        val head = if (tokens.isWord(first, "await")) first + 1 else first
        return call.rest.isEmpty() && head == chain.start && tokens.statementEnd(first) == chain.end
    }

    private fun checked(
        file: SourceFile,
        call: Call,
        next: Int
    ): Boolean {
        val tokens = file.tokens
        val after = call.chain.end
        val block = tokens.enclosings(after).firstOrNull { tokens.isSymbol(it, "{") }
        val limit = minOf(block?.let(tokens::partner) ?: tokens.size, next)
        return file.calls
            .asSequence()
            .filter(::check)
            .any { it.link.index in after until limit }
    }
}

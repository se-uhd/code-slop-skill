package de.seuhd.codeslop.cli.checks.markdown

import java.math.BigInteger

/**
 * The order of two versions of a changelog. Two SemVer 2.0.0 versions follow the precedence of SemVer. Other versions
 * follow their numbers from left to right, and a version that extends another one is newer, such as `2026-11_rev1`
 * after `2026-11`. Two versions with different parts without digits, such as two code names, have no order.
 */
object Versions {
    /** Above zero when [a] is newer than [b], zero when both are equal, below zero when [a] is older, or null. */
    fun compare(
        a: String,
        b: String
    ): Int? {
        val x = SEMVER.matchEntire(a)
        val y = SEMVER.matchEntire(b)
        return if (x != null && y != null) semver(x, y) else parts(a, b)
    }

    private fun semver(
        a: MatchResult,
        b: MatchResult
    ): Int =
        (1..CORE)
            .map { a.groupValues[it].toBigInteger().compareTo(b.groupValues[it].toBigInteger()) }
            .firstOrNull { it != 0 }
            ?: preRelease(a.groupValues[PRE_RELEASE], b.groupValues[PRE_RELEASE])

    private fun preRelease(
        a: String,
        b: String
    ): Int =
        if (a.isEmpty() || b.isEmpty()) {
            b.length.compareTo(a.length)
        } else {
            val x = a.split('.')
            val y = b.split('.')
            x.zip(y).map { (p, q) -> identifier(p, q) }.firstOrNull { it != 0 } ?: x.size.compareTo(y.size)
        }

    private fun identifier(
        a: String,
        b: String
    ): Int {
        val x = number(a)
        val y = number(b)
        return when {
            x != null && y != null -> x.compareTo(y)
            x == null && y == null -> a.compareTo(b)
            else -> if (x == null) 1 else -1
        }
    }

    private fun parts(
        a: String,
        b: String
    ): Int? {
        val x = PART.findAll(a).map { key(it.value) }.toList()
        val y = PART.findAll(b).map { key(it.value) }.toList()
        val (p, q) = x.zip(y).firstOrNull { (p, q) -> p != q } ?: return x.size.compareTo(y.size)
        return if (p is BigInteger && q is BigInteger) p.compareTo(q) else null
    }

    private fun key(part: String): Any = number(part) ?: part

    private fun number(text: String): BigInteger? = text.takeIf(DIGITS::matches)?.toBigInteger()

    // External: https://semver.org/#is-there-a-suggested-regular-expression-regex-to-check-a-semver-string the
    // groups of the major, minor, and patch versions, then the group of the pre-release
    private const val CORE = 3
    private const val PRE_RELEASE = 4
    private val SEMVER =
        Regex(
            """(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)(?:-([0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*))?""" +
                """(?:\+[0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*)?"""
        )
    private val DIGITS = Regex("""\d+""")
    private val PART = Regex("""\d+|\D+""")
}

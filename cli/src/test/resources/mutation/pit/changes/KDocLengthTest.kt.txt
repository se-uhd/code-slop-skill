package de.seuhd.codeslop.detekt

import dev.detekt.api.Config
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class KDocLengthTest {
    private val rule = KDocLength(Config.empty)

    private fun kdoc(lines: Int) = "/**\n" + (1..lines).joinToString("") { " * Line $it.\n" }

    @Test
    fun `KDocLength accepts 6 lines on a type and 3 on a function, with one line per tag`() {
        val code =
            kdoc(6) + " */\nclass Holder {\n" + kdoc(3) + " *\n * @param x the value\n */\n    fun f(x: Int) = x\n}"

        assertEquals(emptyList<String>(), rule.reportedNames(code))
    }

    @Test
    fun `KDocLength reports 7 lines on a type and 4 on a function`() {
        val code = kdoc(7) + " */\nclass Holder {\n" + kdoc(4) + " */\n    fun f() = 1\n}"

        assertEquals(listOf("f", "Holder"), rule.reportedNames(code))
    }

    @Test
    fun `KDocLength reports a tag that takes two lines`() {
        val code = "/**\n * Adds.\n *\n * @param x the value,\n *   which is positive\n */\nfun f(x: Int) = x"

        assertEquals(listOf("f"), rule.reportedNames(code))
    }

    @Test
    fun `KDocLength accepts a KDoc of only tags`() {
        val code =
            "/**\n * @param a the first\n * @param b the second\n * @param c the third\n * @return the sum\n */\n" +
                "fun f(a: Int, b: Int, c: Int) = a + b + c"

        assertEquals(emptyList<String>(), rule.reportedNames(code))
    }

    @Test
    fun `KDocLength reads its limits from the configuration`() {
        val strict = KDocLength(RuleConfig(mapOf("maxTypeLines" to 1, "maxMemberLines" to 1)))
        val code = kdoc(2) + " */\nclass Holder {\n" + kdoc(2) + " */\n    fun f() = 1\n}"

        assertEquals(listOf("f", "Holder"), strict.reportedNames(code))
    }
}

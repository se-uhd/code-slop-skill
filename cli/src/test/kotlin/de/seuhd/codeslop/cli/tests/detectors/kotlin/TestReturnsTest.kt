package de.seuhd.codeslop.cli.tests.detectors.kotlin

import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/** TestReturns gives the kind of the return type of a function by its declaration or its expression body. */
class TestReturnsTest {
    private fun kinds(text: String): List<TestReturns.Kind?> {
        val file = SourceFile("src/test/kotlin/ATest.kt", Languages.byId("kotlin")!!, text)
        return file.tokens.indices
            .filter { file.tokens.isWord(it, "fun") }
            .map { TestReturns.of(file, it) }
    }

    @Test
    fun `reads a declared type, a block body, a body on the next line, an empty expression, and no parameter list`() {
        val text = "fun a(): Int = 1\nfun b(): kotlin.Unit = c()\nfun d() {\n}\nfun e()\n    = 2\nfun f() = \nfun g"

        assertThat(kinds(text))
            .containsExactly(
                TestReturns.Kind.VALUE,
                TestReturns.Kind.UNIT,
                TestReturns.Kind.UNIT,
                TestReturns.Kind.VALUE,
                TestReturns.Kind.UNKNOWN,
                null
            )
        assertThat(kinds("fun h() =")).containsExactly(TestReturns.Kind.UNKNOWN)
    }

    @Test
    fun `reads the last statement of a scope function after its parameters, a loop, or a declaration`() {
        val text =
            """
            fun a() = run { for (i in 1..2) check(i) }
            fun b() = with(x) { val y = 1 }
            fun c() = items.let { (first, second) -> first == second }
            fun d() = run { item -> total += item }
            fun e() = run {
                load()
                42
            }
            val square: (Int) -> Int = { it * it }
            fun i() = run { }
            fun j() = x.let { item -> }
            fun k() = x.let { item:
                Item -> 42 }
            fun f() = load().size
            fun g() = runBlocking<String> { "a" }
            fun h() = x.runTest { }
            """.trimIndent()

        assertThat(kinds(text))
            .containsExactly(
                TestReturns.Kind.UNIT,
                TestReturns.Kind.UNIT,
                TestReturns.Kind.UNKNOWN,
                TestReturns.Kind.UNIT,
                TestReturns.Kind.VALUE,
                TestReturns.Kind.UNIT,
                TestReturns.Kind.UNIT,
                TestReturns.Kind.VALUE,
                TestReturns.Kind.UNKNOWN,
                TestReturns.Kind.VALUE,
                TestReturns.Kind.UNKNOWN
            )
    }
}

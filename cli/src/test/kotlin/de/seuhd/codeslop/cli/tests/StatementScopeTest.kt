package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.check.SuppressionComment
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/** The lines that a suppression comment covers: the statement after it, with its head, its blocks, and its end. */
class StatementScopeTest {
    private fun covered(
        path: String,
        text: String
    ): List<Int> {
        val file = SourceFile(path, Languages.of(path) { text }!!, text)
        val suppressions = Suppressions(file, SuppressionComment(emptyList(), setOf("fixed-wait")), classBodies = false)
        return (1..text.split('\n').size).filter { suppressions.covers("fixed-wait", it) }
    }

    private val comment = "// code-slop: allow fixed-wait the fake server answers late\n"

    @Test
    fun `takes a semicolon of the head of a loop of Go for part of the head and ends at a later one`() {
        val loop = comment + "for i := 0; i < 3;\n\ti++ {\n\tsleep()\n}\nsleep(); sleep()\n"
        val call = comment + "sleep(); sleep()\nsleep()\n"

        assertThat(covered("a_test.go", loop)).containsExactly(1, 2, 3, 4, 5)
        assertThat(covered("a_test.go", call)).containsExactly(1, 2)
    }

    @Test
    fun `ends at a bracket without a partner and at the end of the file`() {
        val open = comment + "if x {\n\tsleep()\n"
        val last = comment + "sleep() ||\n"

        assertThat(covered("a_test.go", open)).containsExactly(1, 2)
        assertThat(covered("a_test.go", last)).containsExactly(1, 2)
    }

    @Test
    fun `covers the indented block of Python only after a colon`() {
        val block =
            "# code-slop: allow fixed-wait the fake server answers late\nfor i in range(3):\n    sleep(1)\n\n" +
                "sleep(2)\n"
        val line = "# code-slop: allow fixed-wait the fake server answers late\nsleep(1)\n    sleep(2)\n"

        assertThat(covered("tests/test_a.py", block)).containsExactly(1, 2, 3)
        assertThat(covered("tests/test_a.py", line)).containsExactly(1, 2)
    }

    @Test
    fun `covers the head of a class over several lines up to its brace, with type parameters and supertypes`() {
        val kotlin =
            comment + "@Tag(\"x\")\ninternal open class A<T>(\n    val b: Int\n)\n" +
                "    : Base(),\n    Other where T : Any {\n    fun c() {}\n}\n"
        val swift = comment + "final class ATests: XCTestCase {\n    func testA() {}\n}\n"
        val script = comment + "test.describe('a', () => {\n  test('b', () => {})\n})\n"
        val single = comment + "object A\nfun b() {}\n"

        assertThat(covered("src/test/kotlin/ATest.kt", kotlin)).containsExactly(1, 2, 3, 4, 5, 6, 7)
        assertThat(covered("Tests/ATests.swift", swift)).containsExactly(1, 2)
        assertThat(covered("a.test.ts", script)).containsExactly(1, 2)
        assertThat(covered("src/test/kotlin/BTest.kt", single)).containsExactly(1, 2)
    }

    @Test
    fun `covers the head of a class after annotations on its line, over parameters, and at the end of the file`() {
        val arguments = "$comment@Tag(\"x\") class A {\n    @Disabled\n    fun c() {}\n}\n"
        val bare = "$comment@Nested @Tag internal class B {\n    fun d() {}\n}\n"
        val wrapped = comment + "class C(\n    val b: Int = 1 +\n        2\n) {\n    fun e() {}\n}\n"
        val last = comment + "object D"

        assertThat(covered("src/test/kotlin/ATest.kt", arguments)).containsExactly(1, 2)
        assertThat(covered("src/test/kotlin/BTest.kt", bare)).containsExactly(1, 2)
        assertThat(covered("src/test/kotlin/CTest.kt", wrapped)).containsExactly(1, 2, 3, 4, 5)
        assertThat(covered("src/test/kotlin/DTest.kt", last)).containsExactly(1, 2)
    }
}

package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/**
 * In each language that `scan-tests` reads, the tests of a file are its outermost statements that are neither a class
 * nor a test group, with the annotations above them.
 */
class TestRangesTest {
    private fun lines(
        path: String,
        text: String
    ): List<IntRange> {
        val file = SourceFile(path, Languages.of(path) { text }!!, text)
        return TestRanges(file).ranges.map { file.tokens.line(it.first)..file.tokens.line(it.last) }
    }

    @Test
    fun `takes each function of Go with its subtests, and a method of a suite`() {
        val text =
            """
            package app

            func TestA(t *testing.T) {
                t.Run("b", func(t *testing.T) {
                    check(t)
                })
            }

            func (s *Suite) TestC() {
                s.Equal(1, 1)
            }
            """.trimIndent()

        assertThat(lines("app_test.go", text)).containsExactly(1..1, 3..7, 9..11)
    }

    @Test
    fun `takes the functions inside the classes of Kotlin, with the annotations on the lines above them`() {
        val text =
            """
            class ATest {
                @Test
                @DisplayName("a")
                fun a() {
                    check()
                }

                @Nested
                inner class B {
                    @Test fun b() = check()
                }

                companion object {
                    const val C = "c"
                }
            }
            """.trimIndent()

        assertThat(lines("src/test/kotlin/ATest.kt", text)).containsExactly(2..6, 10..10, 14..14)
    }

    @Test
    fun `takes each test inside the groups of TypeScript, also nested`() {
        val text =
            """
            import { describe, it } from 'vitest'

            describe('a', () => {
              it('b', () => {
                check()
              })
              describe('c', () => {
                it('d', () => check())
              })
            })
            test.describe('e', () => {
              test('f', () => {})
            })
            """.trimIndent()

        assertThat(lines("src/a.test.ts", text)).containsExactly(1..1, 4..6, 8..8, 12..12)
    }

    @Test
    fun `takes the methods of a class of Python by their indentation, with their decorators`() {
        val text =
            """
            class TestA(unittest.TestCase):
                @mock.patch("x")
                def test_b(self, patched):
                    check()

                def test_c(self):
                    check()


            def test_d():
                check()
            """.trimIndent()

        assertThat(lines("tests/test_a.py", text)).containsExactly(2..4, 6..7, 10..11)
    }

    @Test
    fun `takes the tests of Bats and the functions of Swift inside their class`() {
        val bats = "@test \"a\" {\n  run a\n}\n\nsetup() {\n  b\n}\n"
        val swift = "final class ATests: XCTestCase {\n    func testA() {\n        check()\n    }\n}\n"

        assertThat(lines("test/a.bats", bats)).containsExactly(1..3, 5..7)
        assertThat(lines("Tests/ATests.swift", swift)).containsExactly(2..4)
    }

    @Test
    fun `takes the functions inside a class of Kotlin whose supertypes start the next line`() {
        val text = "class ATest\n    : Base() {\n    @Test\n    fun a() {}\n\n    @Test\n    fun b() {}\n}\n"

        assertThat(lines("src/test/kotlin/ATest.kt", text)).containsExactly(3..4, 6..7)
    }

    @Test
    fun `takes each test inside a group of TypeScript whose table spans several lines`() {
        val text = "describe.each([\n  1,\n  2,\n])('a %s', (n) => {\n  it('b', () => {})\n  it('c', () => {})\n})\n"

        assertThat(lines("src/a.test.ts", text)).containsExactly(5..5, 6..6)
    }

    @Test
    fun `ends at annotations on the last line of a file and at an annotation whose parenthesis stays open`() {
        assertThat(lines("src/test/kotlin/ATest.kt", "fun a() {}\n@Test\n")).containsExactly(1..1, 2..2)
        assertThat(lines("src/test/kotlin/BTest.kt", "@Suppress(\"x\"\nfun a() {}\n").last().last).isEqualTo(2)
    }

    @Test
    fun `keeps a statement of annotations alone at the end of a body and a head without a body`() {
        val text = "class A {\n    fun a() {}\n    @Test\n}\nobject B\n"

        assertThat(lines("src/test/kotlin/ATest.kt", text)).containsExactly(2..2, 3..3, 5..5)
    }
}

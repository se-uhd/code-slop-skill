package de.seuhd.codeslop.cli.tests.detectors.common

import de.seuhd.codeslop.cli.tests.detectors.Detection
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/**
 * `repeats-production-text` leaves out a text that the test expects to be absent, in each language of
 * `repeats-production-text`, and keeps a text that the test expects to be present. Each test file holds both, so that a
 * finding names the lines of the present texts.
 */
class AbsentTextsTest {
    @TempDir
    lateinit var root: Path

    private fun lines(
        path: String,
        text: String,
        production: String
    ): List<Int> =
        Detection(root).lines(TextSpelledTwice(), path, text, mapOf(production to source(production))).distinct()

    private fun source(path: String): String =
        when {
            path.endsWith(".go") -> "package app\n\nfunc greet() string { return \"$GREETING\" }\n"
            path.endsWith(".py") -> "def greet():\n    return \"$GREETING\"\n"
            path.endsWith(".sh") -> "echo \"$GREETING\"\n"
            else -> "val greeting = \"$GREETING\"\n"
        }

    @Test
    fun `leaves out the text of an if of Go whose body fails the test when the condition holds`() {
        val text =
            """
            package app

            func TestGreet(t *testing.T) {
                if got := greet(); strings.Contains(got, "$OLD") {
                    t.Errorf("got %q", got)
                }
                if got := greet(); !strings.Contains(got, "$OLD") {
                    t.Fatal("the greeting lacks the system")
                }
                if strings.HasPrefix(greet(), "$OLD") == false {
                    t.Fatalf("x")
                }
                if greet() == "$GREETING" || strings.HasSuffix(greet(), "$OLD") {
                    t.Error("x")
                }
                if greet() != "$GREETING" {
                    t.Error("x")
                }
                if strings.Contains(greet(), "$OLD") {
                    log.Fatal("x")
                }
                if strings.Contains(greet(), "$OLD") {
                    return
                } else {
                    t.Error("x")
                }
                t.Run("sub", func(tt *testing.T) {
                    if bytes.Contains([]byte(greet()), []byte("$OLD")) {
                        tt.Error("x")
                    }
                })
                if strings.Contains(greet(), "$OLD") {
                    t.Log("x")
                }
            }

            func check(tb testing.TB) {
                if strings.Contains(greet(), "$OLD") {
                    tb.Fatal("x")
                }
            }

            func mocked(m *mock.T) {
                if strings.Contains(greet(), "$OLD") {
                    m.Error("x")
                }
            }
            """.trimIndent()

        assertThat(lines("app/greet_test.go", text, "app/greet.go")).containsExactly(7, 10, 16, 19, 22, 32, 44)
    }

    @Test
    fun `leaves out the text of a False assertion of testify, also of an object and a suite`() {
        val text =
            """
            package app

            import (
                "strings"
                "testing"

                "github.com/stretchr/testify/assert"
                "github.com/stretchr/testify/require"
                "github.com/stretchr/testify/suite"
            )

            func TestGreet(t *testing.T) {
                assert.False(t, strings.Contains(greet(), "$OLD"))
                require.Falsef(t, strings.Contains(greet(), "$OLD"), "run %d", 1)
                assert.True(t, strings.Contains(greet(), "$OLD"))
                assert.True(t, !strings.Contains(greet(), "$OLD"))
                assert.Equal(t, false, strings.Contains(greet(), "$OLD"))
                assert.Equal(t, true, strings.Contains(greet(), "$OLD"))
                a := assert.New(t)
                a.False(strings.Contains(greet(), "$OLD"))
            }

            func (s *GreetSuite) TestGreet() {
                s.False(strings.Contains(greet(), "$OLD"))
                s.Require().False(strings.Contains(greet(), "$OLD"))
            }
            """.trimIndent()

        assertThat(lines("app/greet_test.go", text + SUITE, "app/greet.go")).containsExactly(15, 18)
    }

    @Test
    fun `leaves out the text of an assertion of JUnit and kotlin test that expects the search to fail`() {
        val text =
            """
            assertFalse(greet().contains("$OLD"))
            assertTrue(!greet().contains("$OLD"))
            assertTrue(greet().contains("$OLD"))
            assertTrue("$OLD" !in greet())
            assertTrue("$OLD" in greet())
            assertTrue { !greet().startsWith("$OLD") }
            assertTrue(greet().endsWith("$OLD") == false)
            assertTrue(greet().endsWith("$OLD") != true)
            assertEquals(false, greet().contains("$OLD"))
            assertEquals(true, greet().contains("$OLD"))
            assertFalse(greet() == "$GREETING")
            assertTrue(greet() != "$GREETING")
            assertTrue(greet() == "$GREETING")
            assertTrue(ready && !(greet().contains("$OLD") || done))
            assertTrue(greet().contains("$OLD").not())
            assertTrue(greet().contains("$OLD").toString().isEmpty())
            assertEquals(false || strict, greet().contains("$OLD"))
            assertTrue(!contains("$OLD"))
            assertTrue("$OLD" !in "$GREETING")
            assertEquals(false, "$OLD" in "$GREETING")
            assertEquals(false, "$OLD" in greet())
            """.trimIndent()

        assertThat(lines("src/test/kotlin/GreetTest.kt", text, "src/main/kotlin/Greet.kt"))
            .containsExactly(3, 5, 10, 13, 16, 17, 18, 19, 20)
    }

    @Test
    fun `leaves out the text of AssertJ and expect where the matcher expects false`() {
        val kotlin =
            """
            assertThat(greet().contains("$OLD")).isFalse()
            assertThat(greet().contains("$OLD")).isTrue()
            assertThat(greet().contains("$OLD")).isEqualTo(false)
            """.trimIndent()
        val script =
            """
            expect(greet().includes("$OLD")).toBe(false);
            expect(greet().includes("$OLD")).toBeFalsy();
            expect(greet().includes("$OLD")).not.toBe(true);
            expect(greet().includes("$OLD")).not.toBeTruthy();
            expect(greet().includes("$OLD")).not.toBe(false);
            expect(greet().includes("$OLD")).toStrictEqual(true);
            expect(greet().includes("$OLD")).toMatchSnapshot();
            expect(greet()).not.toContain("$OLD");
            expect(greet().includes("$OLD"));
            """.trimIndent()

        assertThat(lines("src/test/kotlin/GreetTest.kt", kotlin, "src/main/kotlin/Greet.kt")).containsExactly(2)
        assertThat(lines("test/greet.test.ts", script, "src/greet.ts")).containsExactly(5, 6, 7, 9)
    }

    @Test
    fun `leaves out the text of node assert where the test expects false, but not the input of a call`() {
        val text =
            """
            assert.ok(!titles.includes("$OLD"));
            assert.ok(!byTitle.has("$OLD"));
            assert.ok(titles.includes("$OLD"));
            assert.equal(greet().includes("$OLD"), false);
            assert.strictEqual(true, greet().endsWith("$OLD"));
            assert.ok(greet().includes("$OLD") === false);
            assert.ok(greet() !== "$GREETING");
            assert.ok(!titleMatches("$OLD", "$GREETING"));
            checks.ok(greet() !== "$GREETING");
            """.trimIndent()

        assertThat(lines("test/greet.test.ts", text, "src/greet.ts")).containsExactly(3, 5, 8, 9)
    }

    @Test
    fun `leaves out the text of XCTest and unittest where the test expects the search to fail`() {
        val swift =
            """
            XCTAssertTrue(!greet().contains("$OLD"))
            XCTAssertEqual(greet().contains("$OLD"), false)
            XCTAssertTrue(greet().hasPrefix("$OLD"))
            """.trimIndent()
        val python =
            """
            class GreetTest(unittest.TestCase):
                def test_greet(self):
                    self.assertTrue("$OLD" not in greet())
                    self.assertTrue(not greet().startswith("$OLD"))
                    self.assertEqual(greet().endswith("$OLD"), False)
                    self.assertTrue(ready and not greet().endswith("$OLD"))
                    self.assertTrue("$OLD" in greet())
                    self.assertTrue(not not greet().startswith("$OLD"))
            """.trimIndent()

        assertThat(lines("Tests/GreetTests.swift", swift, "Sources/Greet.swift")).containsExactly(3)
        assertThat(lines("test_greet.py", python, "shop/greet.py")).containsExactly(7, 8)
    }

    @Test
    fun `leaves out the text of a test command of Bats that passes without the text`() {
        val text =
            """
            @test "greets" {
              run greet
              [[ ${'$'}output != *"$OLD"* ]]
              [[ "${'$'}output" == *"$OLD"* ]]
              ! [[ "${'$'}output" == *"$OLD"* ]]
              [ ! "${'$'}output" = "$GREETING" ]
              [[ "${'$'}output" != *"a"* && "${'$'}output" == *"$OLD"* ]]
            }
            """.trimIndent()

        assertThat(lines("test/greet.bats", text, "bin/greet.sh")).containsExactly(4, 7)
    }

    private companion object {
        const val GREETING = "Hello and welcome to the old system."
        const val OLD = "welcome to the old system"
        const val SUITE = "\n\ntype GreetSuite struct {\n    suite.Suite\n}\n"
    }
}

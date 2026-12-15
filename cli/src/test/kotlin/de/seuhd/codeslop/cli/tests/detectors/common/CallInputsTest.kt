package de.seuhd.codeslop.cli.tests.detectors.common

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import de.seuhd.codeslop.cli.tests.detectors.RepositoryScan
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/**
 * `repeats-production-text` reads a string literal or a local value among the arguments of a call inside a compared
 * value as a test input. A compared text that the same test also passes as such an argument counts as supplied. A
 * search, a value builder, and a matcher in a chain do not give an input, so their texts stay compared text.
 */
class CallInputsTest {
    @TempDir
    lateinit var root: Path

    private val scan by lazy { RepositoryScan(root) }

    private val searches by lazy {
        RepositoryScan(root, Config(Toml.parse("[tests.searches]\ncalls = ['withText']\nreason = 'the helpers'\n")))
    }

    private val kotlin = mapOf("src/main/kotlin/Notice.kt" to "val notice = \"the channel is archived\"\n")

    @Test
    fun `takes a text of a call in an assertion of Kotlin as an input of the same test`() {
        val text =
            """
            class NoticeTest {
                @Test
                fun echoes() {
                    assertThat(service.echo("the channel is archived now")).isEqualTo("the channel is archived now")
                    assertEquals("the channel is archived today", service.echo(text = "the channel is archived today"))
                }

                @Test
                fun keepsTheText() {
                    val prompt = "a prompt while the channel is archived"
                    assertThat(Notice(prompt).text).isEqualTo(prompt)
                    assertEquals(prompt, Notice(prompt).text)
                }

                @Test
                fun comparesAnotherTest() {
                    assertEquals("the channel is archived now", service.state())
                }
            }
            """.trimIndent()

        assertThat(scan.errors("repeats-production-text", "src/test/kotlin/NoticeTest.kt", text, kotlin))
            .containsExactly(17)
    }

    @Test
    fun `keeps the text of a search, of a builder, and of a matcher of a chain`() {
        val text =
            """
            class NoticeTest {
                @Test
                fun searches() {
                    assertTrue(service.log().contains("the channel is archived now"))
                    assertTrue(contains(service.log(), "the channel is archived now"))
                    assertTrue(contains(render("the channel is archived again"), "x"))
                    assertEquals(listOf("the channel is archived now"), service.states())
                    assertThat(service.state()).isEqualTo(json("the channel is archived now"))
                    assertThat(service.state()).isEqualTo("the channel is archived now")
                    assertTrue(service.log().contains(label("the channel is archived now")))
                }
            }
            """.trimIndent()

        assertThat(scan.errors("repeats-production-text", "src/test/kotlin/NoticeTest.kt", text, kotlin))
            .containsExactly(4, 5, 7, 8, 9, 10)
    }

    @Test
    fun `keeps the text that a search of Go gets, also through a conversion, and takes that of another call`() {
        val production = mapOf("app/notice.go" to "package app\n\nvar notice = \"the channel is archived\"\n")
        val text =
            """
            package app

            func TestNotice(t *testing.T) {
            	if !bytes.Contains(render("the channel is archived now"), []byte("the channel is archived now")) {
            		t.Fatal("x")
            	}
            	if !strings.Contains(state(), string("the channel is archived today")) {
            		t.Fatal("x")
            	}
            	assert.Equal(t, 1, len(withText(posts(t), "the channel is archived again")))
            	assert.True(t, strings.Contains(render("the channel is archived later"), "x"))
            	assert.Equal(t, 1, len(withText(render("the channel is archived soon"), "x")))
            }
            """.trimIndent()

        assertThat(scan.errors("repeats-production-text", "app/notice_test.go", text, production))
            .containsExactly(4, 7)
        assertThat(searches.errors("repeats-production-text", "app/notice_test.go", text, production))
            .containsExactly(4, 7, 10, 12)
    }

    @Test
    fun `takes a text after the label of an argument of Swift and Python as an input`() {
        val swift =
            """
            import XCTest

            func testEcho() {
                XCTAssertEqual(echo(text: "Hello from the variant module today"), "Hello from the variant module today")
            }

            func testOther() {
                XCTAssertEqual(echo(text: "x"), "Hello from the variant module today")
            }
            """.trimIndent()
        val python =
            """
            def test_echo():
                assert echo(text="Hello from the variant module today") == "Hello from the variant module today"


            def test_other():
                assert echo(text="x") == "Hello from the variant module today"
            """.trimIndent()
        val production =
            mapOf(
                "Sources/Greet.swift" to "let greeting = \"Hello from the variant module\"\n",
                "shop/greet.py" to "GREETING = \"Hello from the variant module\"\n"
            )

        assertThat(scan.errors("repeats-production-text", "Tests/EchoTests.swift", swift, production))
            .containsExactly(8)
        assertThat(scan.errors("repeats-production-text", "tests/test_echo.py", python, production))
            .containsExactly(6)
    }

    @Test
    fun `takes the text of a command substitution of Bats as an input, but not that of grep or printf`() {
        val production = mapOf("bin/order.sh" to "echo \"the shop is empty\"\n")
        val text =
            $$"""
            @test "echoes the order" {
              [ "$(bin/order.sh "the order of the shop is empty")" = "the order of the shop is empty" ]
              expected="the order of the shop is empty"
              assert_equal "$(bin/order.sh "$expected" "(x" $(id -u))" "$expected"
            }

            @test "counts the order" {
              [ "$(dm)" = "$(dm_text "$(say issuer 'Synology Inc.' "Let's Encrypt")")" ]
              assert_equal "$(grep -c "the order of the shop is empty" log)" 1
              assert_equal "$(bin/order.sh)" "$(printf '%s' "the order of the shop is empty")"
              assert_equal "$(bin/order.sh "x")" "the order of the shop is empty"
              grep -qF "$(message "the order of the shop is empty")" log
            }
            """.trimIndent()

        assertThat(scan.errors("repeats-production-text", "test/order.bats", text, production))
            .containsExactly(9, 10, 11, 12)
    }
}

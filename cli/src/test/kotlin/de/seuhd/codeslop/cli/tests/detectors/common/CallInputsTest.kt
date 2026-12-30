package de.seuhd.codeslop.cli.tests.detectors.common

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import de.seuhd.codeslop.cli.tests.detectors.RepositoryScan
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/**
 * `fragile-test` reads a string literal or a local variable among the arguments of a call inside a compared
 * value as a test input. A compared text that the same test also passes as such an argument counts as supplied. A
 * search, a value builder, and a matcher in a chain do not give an input, so their texts stay compared text.
 */
class CallInputsTest {
    @TempDir
    lateinit var root: Path

    private val scan by lazy { RepositoryScan(root) }

    private val searches by lazy {
        RepositoryScan(root, Config(Toml.parse("[tests.queries]\ncalls = ['withText']\nreason = 'the helpers'\n")))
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

        assertThat(scan.errors("fragile-test", "src/test/kotlin/NoticeTest.kt", text, kotlin))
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

        assertThat(scan.errors("fragile-test", "src/test/kotlin/NoticeTest.kt", text, kotlin))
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

        assertThat(scan.errors("fragile-test", "app/notice_test.go", text, production))
            .containsExactly(4, 7)
        assertThat(searches.errors("fragile-test", "app/notice_test.go", text, production))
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

        assertThat(scan.errors("fragile-test", "Tests/EchoTests.swift", swift, production))
            .containsExactly(8)
        assertThat(scan.errors("fragile-test", "tests/test_echo.py", python, production))
            .containsExactly(6)
    }

    @Test
    fun `takes a key that looks up a value as an input, and keeps a text in a list and beside a key`() {
        val python =
            """
            def test_rows():
                assert rows["Hello from the variant module"] == 3
                assert rows()[f"{group}: Hello from the variant module"] == 3
                assert rows["today"]["Hello from the variant module"] == 3
                assert rows["today"] == "Hello from the variant module"
                assert rows == ["Hello from the variant module"]
                assert rows in ["Hello from the variant module"]
                assert re.search(r"Hello from the variant module", rows["today"])
            """.trimIndent()
        val kotlin =
            """
            class RowsTest {
                @Test
                fun rows() {
                    assertThat(rows["Hello from the variant module"]).isEqualTo(3)
                    assertThat(rows["today"]).isEqualTo("Hello from the variant module")
                }
            }
            """.trimIndent()
        val production =
            mapOf(
                "shop/greet.py" to "GREETING = \"Hello from the variant module\"\n",
                "src/main/kotlin/Greet.kt" to "val greeting = \"Hello from the variant module\"\n"
            )

        assertThat(scan.errors("fragile-test", "tests/test_rows.py", python, production)).containsExactly(5, 6, 7, 8)
        assertThat(scan.errors("fragile-test", "src/test/kotlin/RowsTest.kt", kotlin, production)).containsExactly(5)
    }

    @Test
    fun `takes the key of a dictionary as an input, and keeps its value and an element of a list`() {
        val python =
            """
            def test_rows():
                assert rows == {"Hello from the variant module": 3, "Hello from the variant module today": 4}
                assert rows == {"today": "Hello from the variant module"}
                assert rows == {"today": 3, "names": ["x", "Hello from the variant module"]}
                assert rows == {f"{group}: Hello from the variant module": 3}
                assert rows == {b"Hello from the variant module": 3}
            """.trimIndent()
        val swift =
            """
            import XCTest

            func testRows() {
                XCTAssertEqual(rows, ["Hello from the variant module": 3])
                XCTAssertEqual(rows, ["today": "Hello from the variant module"])
                XCTAssertEqual(greeting, isToday ? "Hello from the variant module" : "x")
            }
            """.trimIndent()
        val production =
            mapOf(
                "shop/greet.py" to "GREETING = \"Hello from the variant module\"\n",
                "Sources/Greet.swift" to "let greeting = \"Hello from the variant module\"\n"
            )

        assertThat(scan.errors("fragile-test", "tests/test_rows.py", python, production)).containsExactly(3, 4)
        assertThat(scan.errors("fragile-test", "Tests/RowsTests.swift", swift, production)).containsExactly(5, 6)
    }

    @Test
    fun `takes an f-string that a call gets as an input, but not a raw string or a compared f-string`() {
        val python =
            """
            def test_rows():
                assert db.run(f"select the total from {table}").one() == 3
                assert db.run(query=f"select the total from {table} " f"where the total from {day} is set") == 3
                assert db.run("x", f"select the total from {table}" + tail) == 3
                assert re.search(f"select the total from {table}", log())
                assert log() == textwrap.dedent(f"select the total from {table}")
                assert parse(dedent("select the total from")) == 3
                assert db.run(r"select the total from") == 3
                assert log() == f"select the total from {table}"
                assert db.run("select the total from"+"x") == 3
                assert db.run("select the total from" if day else "x") == 3
                assert re.match(f"select the total from {table}", log())
                assert re.fullmatch(f"select the total from {table}", log())
                assert re.findall(f"select the total from {table}", log())
                assert re.finditer(f"select the total from {table}", log())
                assert log() == dedent(f"select the total from {table}")
                assert log() == cleandoc(f"select the total from {table}")
                assert log() == inspect.cleandoc(f"select the total from {table}")
            """.trimIndent()
        val production =
            mapOf("shop/rows.py" to "QUERY = f\"select the total from {table} where the total from {day}\"\n")

        assertThat(scan.errors("fragile-test", "tests/test_rows.py", python, production))
            .containsExactlyElementsOf((4..18) - 7)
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

        assertThat(scan.errors("fragile-test", "test/order.bats", text, production))
            .containsExactly(9, 10, 11, 12)
    }
}

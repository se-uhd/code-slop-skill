package de.seuhd.codeslop.cli.tests.detectors.common

import de.seuhd.codeslop.cli.tests.detectors.RepositoryScan
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/**
 * `repeats-production-text` finds the text of a local value of a test on the line of the text. A check of the same test
 * compares the name as a whole, up to the next assignment of the name. The text is a test input when the test uses the
 * value outside the checks before a check reads it, unless the production code spells out the whole text.
 */
class LocalValuesTest {
    @TempDir
    lateinit var root: Path

    private val scan by lazy { RepositoryScan(root) }

    private val kotlin = mapOf("src/main/kotlin/Notice.kt" to "val notice = \"the channel is archived\"\n")

    @Test
    fun `finds a local value that a check of Kotlin compares as a whole, and no value in a call of a check`() {
        val text =
            """
            class NoticeTest {
                @Test
                fun compares() {
                    val expected = "the channel is archived now"
                    val prompt = "a prompt while the channel is archived"
                    val unread = "the channel is archived today"
                    val rendered = render("the channel is archived again")
                    assertThat(service.reply(prompt)).isEqualTo(expected)
                    assertEquals(rendered, service.state())
                    assertEquals(expected.trim(), service.state())
                }

                @Test
                fun other() {
                    assertEquals(expected, service.state())
                }
            }
            """.trimIndent()

        assertThat(scan.errors("repeats-production-text", "src/test/kotlin/NoticeTest.kt", text, kotlin))
            .containsExactly(4)
    }

    @Test
    fun `leaves out a local value that only a check of absence compares`() {
        val text =
            """
            class NoticeTest {
                @Test
                fun absent() {
                    val unwanted = "the channel is archived now"
                    assertFalse(service.state() == unwanted)
                }
            }
            """.trimIndent()

        assertThat(scan.errors("repeats-production-text", "src/test/kotlin/NoticeTest.kt", text, kotlin)).isEmpty()
    }

    @Test
    fun `takes a local value that the test passes on before the check as an input, unless the production spells it`() {
        val production = kotlin + ("src/main/kotlin/Labels.kt" to "val undo = \"Undo my last change\"\n")
        val text =
            """
            class NoticeTest {
                @Test
                fun echoes() {
                    val prompt = "a prompt while the channel is archived"
                    service.send(prompt)
                    assertEquals(prompt, service.last())
                }

                @Test
                fun clicks() {
                    val label = "Undo my last change"
                    click(label)
                    assertEquals(label, selected())
                }

                @Test
                fun logs() {
                    val expected = "a prompt while the channel is archived"
                    assertEquals(expected, service.last())
                    log(expected)
                }

                @Test
                fun names() {
                    val prompt = "a prompt while the channel is archived"
                    send(form.prompt)
                    render(prompt = "x")
                    assertEquals(prompt, service.last())
                }
            }
            """.trimIndent()

        assertThat(scan.errors("repeats-production-text", "src/test/kotlin/NoticeTest.kt", text, production))
            .containsExactly(11, 18, 25)
    }

    @Test
    fun `reads each local value of Go up to the next assignment of its name, and no use in a failure as an input`() {
        val production = mapOf("app/notice.go" to "package app\n\nvar notice = \"the channel is archived\"\n")
        val text =
            """
            package app

            func TestNotice(t *testing.T) {
            	want := "the channel is archived now"
            	if got := first(); got != want {
            		t.Errorf("got %q, want %q", got, want)
            	}
            	if got := second(); got != want {
            		t.Errorf("got %q", got)
            	}
            	want = "a prompt while the channel is archived"
            	send(want)
            	if got := last(); got != want {
            		t.Errorf("got %q", got)
            	}
            	if want := "the channel is archived again"; last() != want {
            		t.Error("x")
            	}
            }
            """.trimIndent()

        assertThat(scan.errors("repeats-production-text", "app/notice_test.go", text, production))
            .containsExactly(4, 16)
    }

    @Test
    fun `finds a local value of TypeScript in the same test only`() {
        val production = mapOf("src/channel.ts" to "export const archived = 'the channel is archived'\n")
        val text =
            """
            import { describe, expect, it } from 'vitest'

            describe('the channel', () => {
              const shared = 'the channel is archived now'

              it('names the state', () => {
                const expected = 'the channel is archived now'
                expect(state()).toBe(expected)
                expect(state()).toBe(shared)
              })
            })
            """.trimIndent()

        assertThat(scan.errors("repeats-production-text", "src/channel.test.ts", text, production))
            .containsExactly(7)
    }

    @Test
    fun `reads the local values of Bats in each form of an expansion, and a use in a comment as none`() {
        val production = mapOf("bin/order.sh" to "echo \"the shop is empty\"\n")
        val text =
            $$"""
            @test "reports the order" {
              run bin/order.sh
              expected="the order of the shop is empty"
              [ "$output" = $expected ]
            }

            @test "echoes the order" {
              expected="the order of the shop is empty"
              run bin/order.sh "${expected}"
              assert_output "$expected"
            }

            @test "notes the order" {
              expected="the order of the shop is empty"
              # run bin/order.sh "$expected"
              run bin/order.sh
              assert_output "$expected"
            }
            """.trimIndent()

        assertThat(scan.errors("repeats-production-text", "test/order.bats", text, production)).containsExactly(3, 14)
    }

    @Test
    fun `gives a candidate of incidental prose for a local value that no production string contains`() {
        val text =
            """
            class EchoTest {
                @Test
                fun states() {
                    val expected = "a sentence that no document defines at all"
                    assertEquals(expected, state())
                }
            }
            """.trimIndent()

        assertThat(scan.candidates("compares-incidental-prose", "src/test/kotlin/EchoTest.kt", text)).containsExactly(4)
    }
}

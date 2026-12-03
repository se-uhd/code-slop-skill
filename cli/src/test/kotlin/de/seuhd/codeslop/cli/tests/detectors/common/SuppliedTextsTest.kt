package de.seuhd.codeslop.cli.tests.detectors.common

import de.seuhd.codeslop.cli.tests.detectors.RepositoryScan
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/**
 * `repeats-production-text` and `compares-incidental-prose` leave out an asserted text that the same test supplies
 * before it in a string literal outside every check, such as the input of the code under test. A text of another test,
 * of a message, of a failure, of an expectation of a test double, or of an expected value is no input. Neither is a
 * copy of a text that the production code spells out.
 */
class SuppliedTextsTest {
    @TempDir
    lateinit var root: Path

    private val scan by lazy { RepositoryScan(root) }

    @Test
    fun `leaves out the text of an input of the same test function of Go and keeps that of another one`() {
        val production =
            mapOf(
                "business-trip/server/plugin.go" to
                    "package server\n\nfunc (p *Plugin) archived() {\n\tp.API.LogError(\"/business-trip cannot use " +
                    "its channel\", \"error\", \"the channel is archived\")\n}\n"
            )
        val text =
            """
            package e2e

            // withText returns the posts whose message contains each text.
            func withText(posts []string, texts ...string) []string {
            	var out []string
            	for _, p := range posts {
            		if !slices.ContainsFunc(texts, func(s string) bool { return !strings.Contains(p, s) }) {
            			out = append(out, p)
            		}
            	}
            	return out
            }

            func TestAChannelArchivedByHandStaysArchived(t *testing.T) {
            	e := newSession(t)
            	e.emit(protocol.TypeInputMirror, protocol.InputMirror{Text: "a prompt while the channel is archived"})
            	if posts := postsOf(t, e); len(withText(posts, "a prompt while the channel is archived")) != 0 {
            		t.Errorf("the archived channel got the output of the buffer: %v", posts)
            	}
            }

            func TestTheArchivedChannelKeepsTheLastPost(t *testing.T) {
            	got := strings.Join(postsOf(t, newSession(t)), "\n")
            	if !strings.Contains(got, "a prompt while the channel is archived") {
            		t.Errorf("the channel lost its last post: %v", got)
            	}
            }

            func TestTheReportNamesTheText(t *testing.T) {
            	if got := last(t); got != "a prompt while the channel is archived" {
            		t.Errorf("got %q, want %q", got, "a prompt while the channel is archived")
            	}
            }
            """.trimIndent()

        assertThat(scan.errors("repeats-production-text", "pi/test/e2e/phase4_test.go", text, production))
            .containsExactly(24, 30)
    }

    @Test
    fun `keeps a text of an expectation of a mock of testify or gomock and leaves out the result of the mock`() {
        val production = mapOf("app/notice.go" to "package app\n\nvar notice = \"the channel is archived\"\n")
        val text =
            """
            package app

            import (
            	"testing"

            	"github.com/stretchr/testify/assert"
            	"go.uber.org/mock/gomock"
            )

            func TestTestify(t *testing.T) {
            	n := &MockNotifier{}
            	n.On("Send", "the channel is archived now").Return(nil)
            	assert.Equal(t, "the channel is archived now", Archive(n))
            	n.AssertCalled(t, "Send", "the channel is archived now")
            }

            func TestTestifyResult(t *testing.T) {
            	n := &MockNotifier{}
            	n.On("Find", 1).Return("the channel is archived now")
            	assert.Equal(t, "the channel is archived now", Archive(n))
            }

            func TestGomock(t *testing.T) {
            	n := NewMockNotifier(gomock.NewController(t))
            	n.EXPECT().Send("the channel is archived now").Times(1)
            	assert.Equal(t, "the channel is archived now", Archive(n))
            }

            func TestGomockResult(t *testing.T) {
            	n := NewMockNotifier(gomock.NewController(t))
            	n.EXPECT().Find(1).Return("the channel is archived now")
            	assert.Equal(t, "the channel is archived now", Archive(n))
            }
            """.trimIndent()

        assertThat(scan.errors("repeats-production-text", "app/notice_test.go", text, production))
            .containsExactly(13, 26)
    }

    @Test
    fun `keeps a text of a verification or a stub of Mockito and MockK and leaves out the result of a stub`() {
        val production = mapOf("src/main/kotlin/Notice.kt" to "val notice = \"the channel is archived\"\n")
        val mockito =
            """
            import org.mockito.kotlin.verify
            import org.mockito.kotlin.whenever

            class NoticeTest {
                @Test
                fun verifies() {
                    verify(notifier).send("the channel is archived now")
                    assertEquals("the channel is archived now", service.state())
                }

                @Test
                fun stubs() {
                    whenever(repository.find("the channel is archived now")).thenReturn("x")
                    assertEquals("the channel is archived now", service.state())
                }

                @Test
                fun returns() {
                    whenever(repository.find(1)).thenReturn("the channel is archived now")
                    assertEquals("the channel is archived now", service.state())
                }
            }
            """.trimIndent()
        val mockk =
            """
            import io.mockk.every
            import io.mockk.verify

            class NoticeTest {
                @Test
                fun verifies() {
                    verify { notifier.send("the channel is archived now") }
                    assertEquals("the channel is archived now", service.state())
                }

                @Test
                fun stubs() {
                    every { repository.find("the channel is archived now") } returns "x"
                    assertEquals("the channel is archived now", service.state())
                }

                @Test
                fun returns() {
                    every { repository.find(1) } returns "the channel is archived now"
                    assertEquals("the channel is archived now", service.state())
                }
            }
            """.trimIndent()

        assertThat(scan.errors("repeats-production-text", "src/test/kotlin/MockitoTest.kt", mockito, production))
            .containsExactly(8, 14)
        assertThat(scan.errors("repeats-production-text", "src/test/kotlin/MockkTest.kt", mockk, production))
            .containsExactly(8, 14)
    }

    @Test
    fun `takes each function of a class of Kotlin whose supertypes continue after a comma as a test of its own`() {
        val production = mapOf("src/main/kotlin/Notice.kt" to "val notice = \"the channel is archived\"\n")
        val text =
            """
            class NoticeTest : Base(),
                Other {
                @Test
                fun archives() {
                    service.archive("the channel is archived now")
                }

                @Test
                fun reports() {
                    assertEquals("the channel is archived now", service.state())
                }
            }
            """.trimIndent()

        assertThat(scan.errors("repeats-production-text", "src/test/kotlin/NoticeTest.kt", text, production))
            .containsExactly(10)
    }

    @Test
    fun `keeps a text of a verification of MockK that counts the calls`() {
        val production = mapOf("src/main/kotlin/Notice.kt" to "val notice = \"the channel is archived\"\n")
        val text =
            """
            import io.mockk.verify

            class NoticeTest {
                @Test
                fun counts() {
                    verify(exactly = 1) { notifier.send("the channel is archived now") }
                    assertEquals("the channel is archived now", service.state())
                }
            }
            """.trimIndent()

        assertThat(scan.errors("repeats-production-text", "src/test/kotlin/MockkTest.kt", text, production))
            .containsExactly(7)
    }

    @Test
    fun `takes each test inside a group of TypeScript on its own and reads no expectation of a spy as an input`() {
        val production = mapOf("src/channel.ts" to "export const archived = 'the channel is archived'\n")
        val text =
            """
            import { describe, expect, it } from 'vitest'

            describe('the channel', () => {
              const prompt = 'a prompt while the channel is archived'

              it('echoes the prompt', () => {
                send('a prompt while the channel is archived')
                expect(posts()).toContain('a prompt while the channel is archived')
              })

              it('names the state', () => {
                expect(state()).toBe('a prompt while the channel is archived')
              })

              it('notifies nobody', () => {
                expect(notify).not.toHaveBeenCalledWith('a prompt while the channel is archived')
                expect(state()).toBe('a prompt while the channel is archived')
              })
            })
            """.trimIndent()

        assertThat(scan.errors("repeats-production-text", "src/channel.test.ts", text, production))
            .containsExactly(12, 17)
    }

    @Test
    fun `leaves out a part of a template that the test supplies, and another part still counts`() {
        val production =
            mapOf(
                "src/greet.ts" to
                    $$"export const greet = (name) => `Hello and welcome ${name}`\n" +
                    "export const old = 'the old system'\n"
            )
        val text =
            $$"""
            import { expect, test } from 'vitest'

            test('greets', () => {
              const name = user()
              send('welcome to the old system')
              expect(greet(name)).toBe(`${name} welcome to the old system`)
              expect(greet(name)).toBe(`Hello and welcome ${name} welcome to the old system`)
            })
            """.trimIndent()

        assertThat(scan.errors("repeats-production-text", "src/greet.test.ts", text, production)).containsExactly(7)
    }

    @Test
    fun `takes the test functions of Python, Swift, and Bats on their own`() {
        val python =
            """
            class TestShop(unittest.TestCase):
                def test_echo(self):
                    out = shop.echo("the order of the shop is empty")
                    self.assertEqual(out, "the order of the shop is empty")

                def test_state(self):
                    self.assertEqual(shop.state(), "the order of the shop is empty")


            def test_module():
                assert shop.state() == "the order of the shop is empty"
            """.trimIndent()
        val swift =
            """
            import XCTest

            final class OrderTests: XCTestCase {
                func testEcho() {
                    let out = echo("the order of the shop is empty")
                    XCTAssertEqual(out, "the order of the shop is empty")
                }

                func testState() {
                    XCTAssertEqual(state(), "the order of the shop is empty")
                }
            }
            """.trimIndent()
        val bats =
            """
            @test "echoes the order" {
              run bin/order.sh "the order of the shop is empty"
              assert_output "the order of the shop is empty"
            }

            @test "reports the order" {
              run bin/order.sh
              assert_output "the order of the shop is empty"
              refute_output "the order of the shop is empty"
            }
            """.trimIndent()
        val production =
            mapOf(
                "shop/texts.py" to "EMPTY = \"the shop is empty\"\n",
                "Sources/Order.swift" to "let empty = \"the shop is empty\"\n",
                "bin/order.sh" to "echo \"the shop is empty\"\n"
            )

        assertThat(scan.errors("repeats-production-text", "tests/test_shop.py", python, production))
            .containsExactly(7, 11)
        assertThat(scan.errors("repeats-production-text", "Tests/OrderTests.swift", swift, production))
            .containsExactly(10)
        assertThat(scan.errors("repeats-production-text", "test/order.bats", bats, production)).containsExactly(8)
    }

    @Test
    fun `keeps a copy of a production text, a literal after the assertion, an expected value, and a condition`() {
        val production =
            mapOf(
                "blocker/choices.go" to
                    "package blocker\n\nfunc choices(s string) []string {\n" +
                    "\treturn []string{\"Undo my change\", \"Set my times to \" + s, \"refused to review\"}\n}\n" +
                    "\nvar archived = \"the channel is archived\"\n"
            )
        val text =
            """
            package blocker

            func TestChoices(t *testing.T) {
            	for _, choice := range []string{"Undo my change", "Set my times to 08:00-10:00"} {
            		click(t, choice)
            	}
            	if got := buttons(t); !slices.Equal(got, []string{"Undo my change", "Set my times to 08:00-10:00"}) {
            		t.Fatalf("buttons %v", got)
            	}
            }

            func TestLater(t *testing.T) {
            	if got := refusal(); got != "Anthropic refused to review this email" {
            		t.Errorf("got %q", got)
            	}
            	describe(Review{Error: "Anthropic refused to review this email"})
            }

            func TestExpected(t *testing.T) {
            	want := "a prompt while the channel is archived"
            	if got := last(t); got != want {
            		t.Errorf("got %q", got)
            	}
            	if !strings.Contains(logs(t), "a prompt while the channel is archived") {
            		t.Error("no log")
            	}
            }

            func TestCondition(t *testing.T) {
            	if strings.Count(logs(t), "a prompt while the channel is archived") > 1 {
            		t.Fatal("twice")
            	}
            	if got := last(t); got != "a prompt while the channel is archived" {
            		t.Errorf("got %q", got)
            	}
            }
            """.trimIndent()

        assertThat(scan.errors("repeats-production-text", "blocker/choices_test.go", text, production))
            .containsExactly(7, 7, 13, 20, 24, 33)
    }

    @Test
    fun `takes a variable that the test passes on and a named argument as an input, and finds an expected value`() {
        val production = mapOf("src/main/kotlin/Notice.kt" to "val notice = \"the channel is archived\"\n")
        val text =
            """
            class ServiceTest {
                @Test
                fun expected() {
                    val expected = "a prompt while the channel is archived"
                    assertEquals(expected, service.state())
                    assertTrue(service.log().contains("a prompt while the channel is archived"))
                }

                @Test
                fun named() {
                    val reply = service.send(reply = "a prompt while the channel is archived")
                    assertEquals("a prompt while the channel is archived", reply)
                }

                @Test
                fun variable() {
                    val prompt = "a prompt while the channel is archived"
                    service.send(prompt)
                    assertEquals("a prompt while the channel is archived", service.last())
                }
            }
            """.trimIndent()

        assertThat(scan.errors("repeats-production-text", "src/test/kotlin/ServiceTest.kt", text, production))
            .containsExactly(4, 6)
    }

    @Test
    fun `finds an expected value in a variable that the last statement of a test of Python compares`() {
        val production = mapOf("shop/texts.py" to "ARCHIVED = \"the channel is archived\"\n")
        val text =
            """
            def test_log():
                w = "a prompt while the channel is archived"
                assert log() == "a prompt while the channel is archived"
                assert got == w
            """.trimIndent()

        assertThat(scan.errors("repeats-production-text", "tests/test_log.py", text, production)).containsExactly(2, 3)
    }

    @Test
    fun `takes a text that the test appends to a compared variable of Go as an input`() {
        val production = mapOf("app/notice.go" to "package app\n\nvar notice = \"the channel is archived\"\n")
        val text =
            """
            package app

            func TestPrefixed(t *testing.T) {
            	name := session(t)
            	if name == "" {
            		t.Fatal("no session")
            	}
            	e.emit(Prompt{Text: name + " a prompt while the channel is archived"})
            	if got := last(t); got != name+" a prompt while the channel is archived" {
            		t.Errorf("got %q", got)
            	}
            	if got := last(t); got != "the channel is archived now" {
            		t.Errorf("got %q", got)
            	}
            }
            """.trimIndent()

        assertThat(scan.errors("repeats-production-text", "app/notice_test.go", text, production)).containsExactly(12)
    }

    @Test
    fun `leaves a text that the test supplies out of the incidental prose as well`() {
        val text =
            """
            class EchoTest {
                @Test
                fun echoes() {
                    val out = echo("a sentence that no document defines at all")
                    assertEquals("a sentence that no document defines at all", out)
                }

                @Test
                fun states() {
                    assertEquals("a sentence that no document defines at all", state())
                }
            }
            """.trimIndent()

        assertThat(scan.candidates("compares-incidental-prose", "src/test/kotlin/EchoTest.kt", text))
            .containsExactly(10)
    }
}

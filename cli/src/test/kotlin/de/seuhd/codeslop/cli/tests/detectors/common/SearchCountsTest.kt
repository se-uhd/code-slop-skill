package de.seuhd.codeslop.cli.tests.detectors.common

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.tests.detectors.RepositoryScan
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/**
 * `repeats-production-text` reads a comparison of the count of the results of a search with 0 as a check of presence
 * or of absence, in each form of the count of each language. `[tests.searches]` names the searches of a repository for
 * every test file. Each test file holds checks of both kinds, so that a finding names the lines of presence.
 */
class SearchCountsTest {
    @TempDir
    lateinit var root: Path

    private val config =
        Config(mapOf("tests" to mapOf("searches" to SEARCHES)))

    private val production =
        mapOf(
            "server/posts.go" to "package server\n\nvar empty = \"the order of the shop is empty\"\n",
            "shop/texts.py" to "EMPTY = \"the order of the shop is empty\"\n",
            "src/main/kotlin/Shop.kt" to "val empty = \"the order of the shop is empty\"\n",
            "Sources/Shop.swift" to "let empty = \"the order of the shop is empty\"\n",
            "src/shop.ts" to "export const empty = 'the order of the shop is empty'\n"
        )

    private fun errors(
        path: String,
        text: String,
        configuration: Config = config
    ): List<Int> = RepositoryScan(root, configuration).errors("repeats-production-text", path, text, production)

    @Test
    fun `reads len of Go compared with 0 before a failure as a check of the search that the configuration names`() {
        val text =
            """
            package server

            func TestPosts(t *testing.T) {
            	posts := postsOf(t)
            	if len(withText(posts, "the order of the shop is empty")) != 0 {
            		t.Errorf("a post names the empty order: %v", posts)
            	}
            	if len(withText(posts, "the order of the shop is empty")) > 0 {
            		t.Fatal("x")
            	}
            	if 0 < len(withText(posts, "the order of the shop is empty")) {
            		t.Fatal("x")
            	}
            	if len(withText(posts, "the order of the shop is empty")) == 0 {
            		t.Errorf("no post names the empty order: %v", posts)
            	}
            }
            """.trimIndent()

        assertThat(errors("server/posts_test.go", text)).containsExactly(14)
        assertThat(errors("server/posts_test.go", text, Config.EMPTY)).containsExactly(5)
    }

    @Test
    fun `reads 0 left of the comparison with len of Go as well`() {
        val text =
            """
            package server

            func TestPosts(t *testing.T) {
            	posts := postsOf(t)
            	if 0 != len(withText(posts, "the order of the shop is empty")) {
            		t.Errorf("a post names the empty order: %v", posts)
            	}
            	if 0 == len(withText(posts, "the order of the shop is empty")) {
            		t.Errorf("no post names the empty order: %v", posts)
            	}
            }
            """.trimIndent()

        assertThat(errors("server/posts_test.go", text)).containsExactly(8)
    }

    @Test
    fun `reads Empty, Len, and Zero of testify and an equality with 0`() {
        val text =
            """
            package server

            import (
            	"testing"

            	"github.com/stretchr/testify/assert"
            )

            func TestPosts(t *testing.T) {
            	posts := postsOf(t)
            	assert.Empty(t, withText(posts, "the order of the shop is empty"))
            	assert.Len(t, withText(posts, "the order of the shop is empty"), 0)
            	assert.Zero(t, len(withText(posts, "the order of the shop is empty")))
            	assert.Equal(t, 0, len(withText(posts, "the order of the shop is empty")))
            	assert.Len(t, withText(posts, "the order of the shop is empty"), 2)
            }
            """.trimIndent()

        assertThat(errors("server/posts_test.go", text)).containsExactly(15)
    }

    @Test
    fun `reads len of Python in an assert statement and in assertEqual`() {
        val text =
            """
            def test_posts():
                posts = posts_of()
                assert len(withText(posts, "the order of the shop is empty")) == 0
                assert len(withText(posts, "the order of the shop is empty")) != 0
                self.assertEqual(len(withText(posts, "the order of the shop is empty")), 0)
            """.trimIndent()

        assertThat(errors("tests/test_posts.py", text)).containsExactly(4)
    }

    @Test
    fun `reads size and isEmpty of Kotlin, in a condition and in an assertion of AssertJ`() {
        val text =
            """
            class PostsTest {
                @Test
                fun counts() {
                    assertTrue(withText(posts, "the order of the shop is empty").size == 0)
                    assertTrue(withText(posts, "the order of the shop is empty").isEmpty())
                    assertEquals(0, withText(posts, "the order of the shop is empty").size)
                    assertThat(withText(posts, "the order of the shop is empty")).isEmpty()
                    assertThat(withText(posts, "the order of the shop is empty")).hasSize(0)
                    assertTrue(withText(posts, "the order of the shop is empty").isNotEmpty())
                    assertEquals(1, withText(posts, "the order of the shop is empty").size)
                    assertThat(withText(posts, "the order of the shop is empty")).isNotEmpty()
                }
            }
            """.trimIndent()

        assertThat(errors("src/test/kotlin/PostsTest.kt", text)).containsExactly(9, 10, 11)
    }

    @Test
    fun `reads count and isEmpty of Swift`() {
        val text =
            """
            import XCTest

            final class PostsTests: XCTestCase {
                func testCounts() {
                    XCTAssertTrue(withText(posts, "the order of the shop is empty").count == 0)
                    XCTAssertTrue(withText(posts, "the order of the shop is empty").isEmpty)
                    XCTAssertEqual(withText(posts, "the order of the shop is empty").count, 0)
                    XCTAssertTrue(withText(posts, "the order of the shop is empty").count > 0)
                }
            }
            """.trimIndent()

        assertThat(errors("Tests/PostsTests.swift", text)).containsExactly(8)
    }

    @Test
    fun `reads length of TypeScript and the length matchers on a query of Testing Library`() {
        val text =
            """
            import { expect, test } from 'vitest'
            import { screen } from '@testing-library/react'

            test('lists the posts', () => {
              expect(screen.queryAllByText('the order of the shop is empty')).toHaveLength(0)
              expect(screen.queryAllByText('the order of the shop is empty').length).toBe(0)
              expect(screen.queryAllByText('the order of the shop is empty').length === 0).toBe(true)
              expect(postsWith('the order of the shop is empty').length !== 0).toBe(false)
              expect(postsWith('the order of the shop is empty')).toHaveCount(0)
              expect(screen.queryAllByText('the order of the shop is empty')).toHaveLength(1)
            })
            """.trimIndent()

        assertThat(errors("src/posts.test.ts", text)).containsExactly(10)
    }

    private companion object {
        val SEARCHES = mapOf("calls" to listOf("withText", "postsWith"), "reason" to "the e2e helpers")
    }
}

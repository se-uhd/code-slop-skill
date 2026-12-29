package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.tests.detectors.RepositoryScan
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/** A suppression comment on a line of its own covers the whole statement after it, with its condition and its block. */
class SuppressionScopeTest {
    @TempDir
    lateinit var root: Path

    private val scan by lazy { RepositoryScan(root) }

    private fun issues(
        files: Map<String, String>,
        path: String
    ) = scan.scan(files, listOf(path)).errors.map { it.rule to it.line }

    @Test
    fun `covers a condition of Go over several lines that starts with a call, also after the statement of its head`() {
        val production =
            "package post\n\nfunc message() string { return \"the list of the theses changed today\" }\n" +
                "func other() string { return \"a second message of the production code\" }\n"
        val text =
            """
            package post

            func TestPost(t *testing.T) {
            	got := message()
            	// code-slop: allow fragile-test the posts that the documentation shows
            	if !strings.Contains(got, "x") ||
            		!strings.HasPrefix(got, "the list of the theses changed today") {
            		t.Errorf("post: %s", got)
            	}
            	// code-slop: allow fragile-test the posts that the documentation shows
            	if got := other(); !strings.Contains(got, "y") ||
            		!strings.HasPrefix(got, "a second message of the production code") {
            		t.Errorf("post: %s", got)
            	}
            	if !strings.HasPrefix(got, "the list of the theses changed today") {
            		t.Errorf("post: %s", got)
            	}
            }
            """.trimIndent()

        assertThat(issues(mapOf("post.go" to production, "post_test.go" to text), "post_test.go"))
            .containsExactly("fragile-test" to 15)
    }

    @Test
    fun `covers a statement of Python with its indented block and a line that a backslash continues`() {
        val production = "TEXTS = [\"the order of the shop is empty\", \"the cart of the shop is full\"]\n"
        val text =
            """
            # code-slop: allow fragile-test the message that the documentation quotes
            def test_message():
                out = describe()

                assert out == "the order of the shop is empty"
                assert describe($QUOTES
            a customer$QUOTES) == "the order of the shop is empty"


            def test_cart():
                # code-slop: allow fragile-test the message that the documentation quotes
                assert cart() == \
                    "the cart of the shop is full"
                assert cart() == "the cart of the shop is full"
            """.trimIndent()

        assertThat(issues(mapOf("shop/texts.py" to production, "tests/test_texts.py" to text), "tests/test_texts.py"))
            .containsExactly("fragile-test" to 14)
    }

    private companion object {
        const val QUOTES = "\"\"\""
    }
}

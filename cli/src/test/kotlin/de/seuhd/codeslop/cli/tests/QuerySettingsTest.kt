package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import de.seuhd.codeslop.cli.tests.detectors.RepositoryScan
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/**
 * `[tests.queries]` accepts the keys `calls` and `present`, as `[queries]` in a profile does. A scan fails on any
 * other key, on a value that is not an array of strings, and on a pattern that is not a regular expression, and it then
 * does not read a query.
 */
class QuerySettingsTest {
    @TempDir
    lateinit var root: Path

    private fun config(toml: String) = Config(Toml.parse(toml))

    @Test
    fun `reads the calls and the matchers of a table without a problem`() {
        val reason = "reason = 'the helpers of the e2e tests'\n"
        val table = "[tests.queries]\ncalls = ['withText', 'posts\\w+']\npresent = ['seen']\n$reason"
        val searches = QuerySettings.of(config(table))

        assertThat(QuerySettings.problems(config("[tests.queries]\ncalls = ['withText']\n$reason"))).isEmpty()
        assertThat(searches.searches("withText")).isTrue()
        assertThat(searches.searches("postsOf")).isTrue()
        assertThat(searches.searches("post")).isFalse()
        assertThat(searches.present).containsExactly("seen")
        assertThat(QuerySettings.problems(Config.EMPTY)).isEmpty()
    }

    @Test
    fun `refuses a value of the wrong type and a pattern that is no regular expression, but no key`() {
        val unknown = config("[tests.queries]\ncall = ['withText']\n")
        val calls = config("[tests.queries]\ncalls = 'withText'\n")
        val present = config("[tests.queries]\npresent = [1]\nreason = 'the e2e helpers'\n")
        val pattern = config("[tests.queries]\ncalls = ['withText', 'posts(']\nreason = 'the e2e helpers'\n")
        val table = config("[tests]\nqueries = 'withText'\n")

        assertThat(QuerySettings.problems(unknown)).isEmpty()
        assertThat(QuerySettings.problems(calls)).singleElement().asString().contains("calls")
        assertThat(QuerySettings.problems(present)).singleElement().asString().contains("present")
        assertThat(QuerySettings.problems(pattern)).singleElement().asString().contains("posts(")
        assertThat(QuerySettings.problems(table)).singleElement().asString().contains("[tests.queries]")
        assertThat(QuerySettings.of(pattern).calls).isEmpty()
    }

    @Test
    fun `refuses a search without a reason, with a blank reason, and with a reason that is no string`() {
        val none = config("[tests.queries]\ncalls = ['withText']\n")
        val short = config("[tests.queries]\npresent = ['seen']\nreason = ' '\n")
        val number = config("[tests.queries]\ncalls = ['withText']\nreason = 2\n")
        val empty = config("[tests.queries]\ncalls = []\n")

        assertThat(QuerySettings.problems(none)).singleElement().asString().contains("reason")
        assertThat(QuerySettings.problems(short)).singleElement().asString().contains("reason")
        assertThat(QuerySettings.problems(number)).singleElement().asString().contains("reason")
        assertThat(QuerySettings.problems(empty)).isEmpty()
        assertThat(QuerySettings.of(none).calls).isEmpty()
    }

    @Test
    fun `fails a scan on a problem of the table and reads the text of the call that it cannot read as an input`() {
        val production =
            mapOf("server/posts.go" to "package server\n\nvar empty = \"the order of the shop is empty\"\n")
        val text =
            """
            package server

            func TestPosts(t *testing.T) {
            	if len(withText(postsOf(t), "the order of the shop is empty")) != 0 {
            		t.Errorf("a post names the empty order")
            	}
            }
            """.trimIndent()
        val scan = RepositoryScan(root, config("[tests.queries]\ncalls = ['withText(']\nreason = 'the e2e helpers'\n"))

        val result = scan.scan(production + ("server/posts_test.go" to text), listOf("server/posts_test.go"))

        assertThat(result.configIssues.map { it.kind }).containsExactly("invalid-setting")
        assertThat(result.configIssues).singleElement().asString().contains("[tests.queries]", "withText(")
        assertThat(result.errors).isEmpty()
    }
}

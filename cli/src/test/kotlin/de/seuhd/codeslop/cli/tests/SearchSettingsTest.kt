package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import de.seuhd.codeslop.cli.tests.detectors.RepositoryScan
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/**
 * `[tests.searches]` takes the keys `calls` and `present` of `[searches]` of a profile. A scan fails on another key, on
 * a value that is no array of strings, and on a pattern that is no regular expression, and it reads no search then.
 */
class SearchSettingsTest {
    @TempDir
    lateinit var root: Path

    private fun config(toml: String) = Config(Toml.parse(toml))

    @Test
    fun `reads the calls and the matchers of a table without a problem`() {
        val reason = "reason = 'the helpers of the e2e tests'\n"
        val table = "[tests.searches]\ncalls = ['withText', 'posts\\w+']\npresent = ['seen']\n$reason"
        val searches = SearchSettings.of(config(table))

        assertThat(SearchSettings.problems(config("[tests.searches]\ncalls = ['withText']\n$reason"))).isEmpty()
        assertThat(searches.searches("withText")).isTrue()
        assertThat(searches.searches("postsOf")).isTrue()
        assertThat(searches.searches("post")).isFalse()
        assertThat(searches.present).containsExactly("seen")
        assertThat(SearchSettings.problems(Config.EMPTY)).isEmpty()
    }

    @Test
    fun `refuses an unknown key, a value of the wrong type, and a pattern that is no regular expression`() {
        val unknown = config("[tests.searches]\ncall = ['withText']\n")
        val calls = config("[tests.searches]\ncalls = 'withText'\n")
        val present = config("[tests.searches]\npresent = [1]\nreason = 'the e2e helpers'\n")
        val pattern = config("[tests.searches]\ncalls = ['withText', 'posts(']\nreason = 'the e2e helpers'\n")
        val table = config("[tests]\nsearches = 'withText'\n")

        assertThat(SearchSettings.problems(unknown)).singleElement().asString().contains("call")
        assertThat(SearchSettings.problems(calls)).singleElement().asString().contains("calls")
        assertThat(SearchSettings.problems(present)).singleElement().asString().contains("present")
        assertThat(SearchSettings.problems(pattern)).singleElement().asString().contains("posts(")
        assertThat(SearchSettings.problems(table)).singleElement().asString().contains("[tests.searches]")
        assertThat(SearchSettings.of(pattern).calls).isEmpty()
    }

    @Test
    fun `refuses a search without a reason of at least two words and a reason that is no string`() {
        val none = config("[tests.searches]\ncalls = ['withText']\n")
        val short = config("[tests.searches]\npresent = ['seen']\nreason = 'helpers'\n")
        val number = config("[tests.searches]\ncalls = ['withText']\nreason = 2\n")
        val empty = config("[tests.searches]\ncalls = []\n")

        assertThat(SearchSettings.problems(none)).singleElement().asString().contains("reason")
        assertThat(SearchSettings.problems(short)).singleElement().asString().contains("reason")
        assertThat(SearchSettings.problems(number)).singleElement().asString().contains("reason")
        assertThat(SearchSettings.problems(empty)).isEmpty()
        assertThat(SearchSettings.of(none).calls).isEmpty()
    }

    @Test
    fun `fails a scan on a problem of the table and finds the text of the check that it cannot read`() {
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
        val scan = RepositoryScan(root, config("[tests.searches]\ncalls = ['withText(']\nreason = 'the e2e helpers'\n"))

        val result = scan.scan(production + ("server/posts_test.go" to text), listOf("server/posts_test.go"))

        assertThat(result.configViolations).singleElement().asString().contains("[tests.searches]", "withText(")
        assertThat(result.errors.map { it.rule to it.line }).containsExactly("repeats-production-text" to 4)
    }
}

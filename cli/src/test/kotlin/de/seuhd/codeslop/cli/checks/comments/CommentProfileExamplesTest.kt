package de.seuhd.codeslop.cli.checks.comments

import de.seuhd.codeslop.cli.catalog.Profile
import de.seuhd.codeslop.cli.check.CheckRequest
import de.seuhd.codeslop.cli.check.CheckTarget
import de.seuhd.codeslop.cli.checks.Checks
import de.seuhd.codeslop.cli.checks.testing.GitRepository
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import de.seuhd.codeslop.cli.lang.Languages
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource
import java.nio.file.Path

/**
 * The comment profile examples for the rules that `check-comments` checks, each as a whole file of its language, named
 * by its extension or its file name, with only its rule in `[comments] rules`. A doc comment has at most 4 lines, and
 * each `ADR-<number>` in an example names a record.
 */
class CommentProfileExamplesTest {
    @TempDir
    private lateinit var dir: Path

    /** The bad and the good example of [rule] in the comment profile [profile] of [language]. */
    data class Example(
        val profile: String,
        val language: String,
        val rule: String,
        val bad: String,
        val good: String
    ) {
        override fun toString(): String = "$profile $rule"
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("examples")
    fun `the bad example fails with its rule, and the good example passes`(example: Example) {
        val bad = rules(example, "bad", example.bad)
        val good = rules(example, "good", example.good)

        assertThat(bad).contains(KINDS.getValue(example.rule))
        assertThat(good).isEmpty()
    }

    private fun rules(
        example: Example,
        name: String,
        text: String
    ): List<String> {
        val repository = GitRepository.init(dir.resolve(name))
        RECORD.findAll(text).forEach { repository.write("docs/adr/${it.groupValues[1]}-record.md", "# Record\n") }
        val language = checkNotNull(Languages.byId(example.language))
        val path = language.extensions.firstOrNull()?.let { "example.$it" } ?: language.fileNames.first()
        repository.write(path, text + "\n")
        val toml =
            "[comments]\nlanguages = [\"${example.language}\"]\nrules = [\"${example.rule}\"]\nmax-doc-lines = 4\n"
        val request = CheckRequest(repository.root, Config(Toml.parse(toml)), CheckTarget.Files(listOf(Path.of(path))))
        val issues = Checks.comments.check(request).issues
        return issues.map { it.kind }
    }

    @Test
    fun `each convention of a comment profile names check-comments or a rule of detekt`() {
        val tools =
            Profile.bundled
                .filter { it.kind == "comments" }
                .flatMap { profile -> profile.config.tables("convention").map { it.string("tool").orEmpty() } }

        assertThat(tools).isNotEmpty().allMatch { it == Checks.comments.name || it.startsWith("detekt: ") }
    }

    companion object {
        private val RECORD = Regex("""ADR-(\d+)""")

        private val KINDS =
            mapOf(
                "comment-is-a-reference" to "comment-that-is-not-a-reference",
                "short-reference" to "long-reference",
                "short-doc-comment" to "long-doc-comment",
                "contract-has-doc-comment" to "contract-without-doc-comment"
            )

        @JvmStatic
        fun examples(): List<Example> =
            Profile.bundled.filter { it.kind == "comments" }.flatMap { profile ->
                profile.config.tables("convention").filter { it.string("tool") == Checks.comments.name }.map {
                    Example(
                        profile.id,
                        profile.language,
                        checkNotNull(it.string("check")),
                        checkNotNull(it.string("bad")),
                        checkNotNull(it.string("good"))
                    )
                }
            }
    }
}

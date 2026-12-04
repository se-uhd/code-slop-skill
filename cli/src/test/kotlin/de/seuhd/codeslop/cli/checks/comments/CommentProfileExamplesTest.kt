package de.seuhd.codeslop.cli.checks.comments

import de.seuhd.codeslop.cli.catalog.Profile
import de.seuhd.codeslop.cli.check.CheckRequest
import de.seuhd.codeslop.cli.check.CheckTarget
import de.seuhd.codeslop.cli.checks.CommentCheck
import de.seuhd.codeslop.cli.checks.testing.GitRepository
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import de.seuhd.codeslop.cli.lang.Languages
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource
import java.nio.file.Path

/**
 * The examples of the rules that `check-comments` checks in the comment profiles, each as a whole file of its language,
 * named by its extension or by its file name. A doc comment has at most 4 lines, and each `ADR-<number>` of an example
 * names a record.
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

        assertThat(bad).contains(example.rule)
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
        val toml = "[comments]\nlanguages = [\"${example.language}\"]\nmax-doc-lines = 4\n"
        val request = CheckRequest(repository.root, Config(Toml.parse(toml)), CheckTarget.Files(listOf(Path.of(path))))
        return CommentCheck().check(request).violations.map { it.message.substringAfterLast('(').removeSuffix(").") }
    }

    companion object {
        private val RECORD = Regex("""ADR-(\d+)""")

        @JvmStatic
        fun examples(): List<Example> =
            Profile.bundled.filter { it.kind == "comments" }.flatMap { profile ->
                profile.config.tables("rule").filter { it.string("tool") == "check-comments" }.map {
                    Example(
                        profile.id,
                        profile.language,
                        checkNotNull(it.string("id")),
                        checkNotNull(it.string("bad")),
                        checkNotNull(it.string("good"))
                    )
                }
            }
    }
}

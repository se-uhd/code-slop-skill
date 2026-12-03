package de.seuhd.codeslop.cli.checks.commit

import de.seuhd.codeslop.cli.check.CheckRequest
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.CheckTarget
import de.seuhd.codeslop.cli.checks.CommitCheck
import de.seuhd.codeslop.cli.checks.testing.GitRepository
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/**
 * `[commit] subject = "plain"` takes a subject without a type and a scope, as pi-mattermost writes it. The limits, the
 * period, the body, and the trailers still apply, and a key of the type or the scope is a failure of the check.
 */
class PlainSubjectTest {
    @TempDir
    private lateinit var dir: Path

    private fun config(toml: String) = Config(Toml.parse(toml))

    private val plain = CommitMessage(CommitFormat.from(config(PLAIN)))

    @Test
    fun `the table chooses a plain subject, and Conventional Commits stay the default`() {
        assertThat(CommitFormat.from(config(PLAIN)).subjectStyle).isEqualTo(CommitFormat.SubjectStyle.PLAIN)
        assertThat(CommitFormat.from(config("subject = \"Conventional\"\n")).subjectStyle)
            .isEqualTo(CommitFormat.SubjectStyle.CONVENTIONAL)
        assertThat(CommitFormat.from(Config.EMPTY).subjectStyle).isEqualTo(CommitFormat.SubjectStyle.CONVENTIONAL)
        assertThatThrownBy { CommitFormat.from(config("subject = \"free\"\n")) }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("free")
    }

    @Test
    fun `a plain subject takes no key of the type or the scope`() {
        listOf("types = [\"feat\"]", "scopes = [\"cli\"]", "scope-pattern = \"[a-z]+\"", "scope-required = true")
            .forEach { key ->
                assertThatThrownBy { CommitFormat.from(config("$PLAIN$key\n")) }
                    .describedAs(key)
                    .isInstanceOf(IllegalArgumentException::class.java)
                    .hasMessageContaining(key.substringBefore(" ="))
            }
        assertThat(CommitFormat.from(config("types = [\"feat\"]\nsubject = \"conventional\"\n")).types)
            .containsExactly("feat")
    }

    @Test
    fun `a plain subject passes with the limits, the period, the free body, and the trailers of the table`() {
        val message =
            "Apply the sixty-fourth review, which ends gate B\n\nThe review found two stale rows.\n\n" +
                "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>\n"

        assertThat(plain.check(message, fromFile = false)).isEmpty()
        assertThat(plain.check("feat: add a greeting\n", fromFile = false)).isEmpty()
        assertThat(plain.check("Apply the review.\n", fromFile = false)).singleElement().asString().contains("period")
        assertThat(plain.check("${"a".repeat(73)}\n", fromFile = false))
            .singleElement()
            .asString()
            .contains("subject", "73")
        assertThat(plain.check("Apply the review\n\n${"b".repeat(73)}\n", fromFile = false))
            .singleElement()
            .asString()
            .contains("73")
            .doesNotContain("subject")
        assertThat(plain.check(" \n\nThe body.\n", fromFile = false)).singleElement().asString().contains("empty")
        assertThat(CommitMessage(CommitFormat()).check("Apply the review\n", fromFile = false)).hasSize(1)
    }

    @Test
    fun `check-commit checks a range of plain subjects and fails on a key of the scope`() {
        val repository = GitRepository.init(dir.resolve("repo"))
        repository.commit("test@example.org", "Pin Mattermost 12.1.1, and record the check of /fork and the deletions")
        val sha = repository.commit("test@example.org", "Record the update of the Mac mini and the stop of mmpi.")

        fun check(toml: String) =
            CommitCheck().check(CheckRequest(repository.root, config(toml), CheckTarget.Commits("HEAD")))

        val result = check("[commit]\n$PLAIN")
        val broken = check("[commit]\n${PLAIN}scope-directories = [\"internal/*\"]\n")

        assertThat(result.violations.map { it.path }).containsExactly("commit ${sha.take(7)}")
        assertThat(result.violations.single().message).contains("period")
        assertThat(broken.exitCode).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(broken.failures.single()).contains("scope-directories")
    }

    private companion object {
        const val PLAIN = "subject = \"plain\"\nmax-subject = 72\nmax-line = 72\nsubject-period = false\n"
    }
}

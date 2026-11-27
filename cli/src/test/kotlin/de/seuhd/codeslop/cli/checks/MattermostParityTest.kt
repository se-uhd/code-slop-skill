package de.seuhd.codeslop.cli.checks

import de.seuhd.codeslop.cli.check.CheckRequest
import de.seuhd.codeslop.cli.check.CheckTarget
import de.seuhd.codeslop.cli.checks.testing.Fixture
import de.seuhd.codeslop.cli.checks.testing.GitRepository
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

/**
 * Compares the checks under the settings of mattermost-plugins with `textcheck` of mattermost-plugins on the same
 * files. `expected-old/` holds what `textcheck check`, `textcheck comments`, and `textcheck comments --drafts` printed
 * and the rule lists that `textcheck rules` wrote, and each setting changes the result when it is missing. The
 * comparison with `textcheck check` covers only the Markdown files and leaves out the ADR rules, which stay in
 * textcheck.
 */
class MattermostParityTest {
    @TempDir
    private lateinit var dir: Path

    private var runs = 0
    private val toml = Fixture.text(FIXTURE, "code-slop.toml")

    private fun repository(vararg limits: String): GitRepository {
        val repository = Fixture.copy(FIXTURE, dir.resolve("run-${runs++}"))
        val file = repository.root.resolve("config/limits.yml")
        Files.writeString(file, Fixture.without(Files.readString(file), *limits))
        return repository
    }

    private fun markdown(
        repository: GitRepository,
        config: String = toml,
        fix: Boolean = false
    ): List<String> {
        val request =
            CheckRequest(repository.root, Config(Toml.parse(config)), CheckTarget.Files(emptyList()), fix = fix)
        return runCatching { Fixture.locations(MarkdownCheck().check(request).violations) }
            .getOrElse { listOf("failed: ${it.message}") }
    }

    private fun comments(
        drafts: Boolean,
        config: String = toml
    ): List<String> {
        val root = repository().root
        val request = CheckRequest(root, Config(Toml.parse(config)), CheckTarget.Files(emptyList()), drafts = drafts)
        return Fixture.locations(CommentCheck().check(request).violations)
    }

    private val oldMarkdown =
        Fixture
            .locations(Fixture.text(FIXTURE, "expected-old/check.txt"))
            .filterNot { it.startsWith("doc/adr/") || it.endsWith(".go") || it.contains(".go:") }

    @Test
    fun `the Markdown files and the rule lists fail as in textcheck check`() {
        assertThat(markdown(repository())).isEqualTo(oldMarkdown)
    }

    @Test
    fun `the fix writes the rule lists that textcheck rules wrote`() {
        val repository = repository()

        markdown(repository, fix = true)

        assertThat(Files.readString(repository.root.resolve("CLAUDE.md")))
            .isEqualTo(Fixture.text(FIXTURE, "expected-old/CLAUDE.md.in"))
        assertThat(Files.readString(repository.root.resolve("AGENTS.md")))
            .isEqualTo(Fixture.text(FIXTURE, "expected-old/AGENTS.md.in"))
    }

    @Test
    fun `a pointer to a draft passes only with drafts, as in textcheck comments`() {
        assertThat(comments(drafts = false)).isEqualTo(Fixture.locations(Fixture.text(FIXTURE, OLD_COMMENTS)))
        assertThat(comments(drafts = true)).isEqualTo(Fixture.locations(Fixture.text(FIXTURE, OLD_DRAFTS)))
        assertThat(comments(drafts = true, config = Fixture.without(toml, "draft-flag")))
            .isNotEqualTo(Fixture.locations(Fixture.text(FIXTURE, OLD_DRAFTS)))
    }

    @Test
    fun `each setting restores a rule of textcheck`() {
        val limits = listOf("recordDate", "lineLength: false")
        val keys = listOf("begin", "check-paths", "absent-paths")

        assertThat(limits.filter { markdown(repository(it)) == oldMarkdown }).isEmpty()
        assertThat(keys.filter { markdown(repository(), Fixture.without(toml, it)) == oldMarkdown }).isEmpty()
    }

    @Test
    fun `the separator of the table needs the spaced style`() {
        val repository = repository()

        markdown(repository, Fixture.without(toml, "table-style"), fix = true)

        assertThat(Files.readString(repository.root.resolve("AGENTS.md")))
            .isNotEqualTo(Fixture.text(FIXTURE, "expected-old/AGENTS.md.in"))
    }

    private companion object {
        const val FIXTURE = "mattermost-plugins"
        const val OLD_COMMENTS = "expected-old/comments.txt"
        const val OLD_DRAFTS = "expected-old/comments-drafts.txt"
    }
}

package de.seuhd.codeslop.cli.checks.comments

import de.seuhd.codeslop.cli.check.CheckRequest
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.CheckTarget
import de.seuhd.codeslop.cli.check.Issue
import de.seuhd.codeslop.cli.checks.CommentCheck
import de.seuhd.codeslop.cli.checks.testing.GitRepository
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/** The reference forms for `comment-is-a-reference` in the folder layouts of other repositories. */
class ReferenceFormsTest {
    @TempDir
    private lateinit var dir: Path
    private var repositories = 0

    private fun result(
        files: Map<String, String>,
        toml: String
    ): CheckResult {
        val repository = GitRepository.init(dir.resolve("repo${repositories++}"))
        files.forEach { [path, text] -> repository.write(path, text) }
        val request = CheckRequest(repository.root, Config(Toml.parse(toml)), CheckTarget.Files(emptyList()))
        return CommentCheck().check(request)
    }

    private fun issues(
        files: Map<String, String>,
        toml: String
    ): List<Issue> = result(files, toml).issues

    private fun lines(
        files: Map<String, String>,
        toml: String
    ): List<Int?> = issues(files, toml).filter { it.path == "a.py" }.map { it.line }

    private fun rows(
        files: Map<String, String>,
        toml: String
    ): List<Pair<Int?, String>> = issues(files, toml).filter { it.path == "a.py" }.map { it.line to it.kind }

    private fun code(vararg comments: String): String =
        comments.withIndex().joinToString("") { [index, comment] -> "# $comment\nx$index = 1\n" }

    @Test
    fun `a reference to a document names any Markdown file of the repository that exists, with its anchor`() {
        val files =
            mapOf(
                "doc/design.md" to "# Design\n\n## Cache\n\n## \u2764\uFE0F Größe\n",
                "ARCHITECTURE.md" to "# Architecture\n\n## Cache\n",
                "a.py" to
                    code(
                        "doc/design.md#cache the reason",
                        "ARCHITECTURE.md#cache the reason",
                        "ARCHITECTURE.md the overview",
                        "doc/design.md#missing the reason",
                        "doc/missing.md the reason",
                        "../outside.md the reason",
                        "doc/design.md#\uFE0F-größe the reason",
                        "doc/design.md#-größe the reason"
                    )
            )

        val toml = "[comments]\nlanguages = [\"python\"]\nreferences = [\"doc\"]\n"

        assertThat(rows(files, toml)).containsExactly(
            7 to "reference-to-missing-heading",
            9 to "reference-to-missing-document",
            11 to "reference-to-missing-document",
            15 to "reference-to-missing-heading"
        )
    }

    @Test
    fun `an ADR reference takes a hyphen or a space and any number of digits, and names a record by its number`() {
        val files =
            mapOf(
                "docs/adr/001-cache.md" to "# Cache\n",
                "a.py" to
                    code("ADR-001 the cache", "ADR-1 the cache", "ADR 1: the cache", "ADR-0001 the cache", "ADR-2 x")
            )

        assertThat(rows(files, "$PYTHON\nadr-directory = \"docs/adr\"\n"))
            .containsExactly(9 to "reference-to-missing-record")
    }

    @Test
    fun `the records of a folder with numbers of four digits match a reference with fewer digits`() {
        val files = mapOf("docs/decisions/0001-cache.md" to "# Cache\n", "a.py" to code("ADR-1 the cache", "ADR-12 x"))

        assertThat(lines(files, "$PYTHON\nadr-directory = \"docs/decisions\"\n")).containsExactly(3)
    }

    @Test
    fun `without adr-directory, the first folder of decision records that exists holds the records`() {
        val references = code("ADR-1 the first", "ADR-2 the second")
        val both = mapOf("docs/adr/001-a.md" to "# A\n", "doc/adr/002-b.md" to "# B\n", "a.py" to references)
        val doc = mapOf("doc/adr/002-b.md" to "# B\n", "a.py" to references)
        val decisions = mapOf("docs/decisions/0002-b.md" to "# B\n", "a.py" to references)
        val older = mapOf("doc/decisions/0002-b.md" to "# B\n", "a.py" to references)

        assertThat(lines(both, PYTHON)).containsExactly(3)
        assertThat(lines(doc, PYTHON)).containsExactly(1)
        assertThat(lines(decisions, PYTHON)).containsExactly(1)
        assertThat(lines(older, PYTHON)).containsExactly(1)
    }

    @Test
    fun `without adr-directory and without a folder of decision records, the message names the key`() {
        val found = issues(mapOf("a.py" to code("ADR-1 the cache")), PYTHON)

        assertThat(found.map { it.line to it.kind }).containsExactly(1 to "reference-to-missing-record")
        assertThat(found.single().message).contains("[comments] adr-directory")
    }

    @Test
    fun `external-prefix sets the form of an external constraint, and the message names that form`() {
        val comments = code("See: https://example.org/x The client cuts the line.", "External: https://example.org/x y")

        val own = issues(mapOf("a.py" to comments), "$PYTHON\nexternal-prefix = \"See: \"\n")
        val default = issues(mapOf("a.py" to comments), PYTHON)

        assertThat(own.map { it.line }).containsExactly(3)
        assertThat(own.single().message).contains("See: ")
        assertThat(default.map { it.line }).containsExactly(1)
    }

    @Test
    fun `a comment that is no reference names the forms of the references that the repository allows`() {
        fun forms(references: String): Pair<List<String>, Boolean> {
            val toml = "[comments]\nlanguages = [\"python\"]\nreferences = [$references]"
            val message = issues(mapOf("a.py" to code("The cache holds the prices.")), toml).single().message
            return QUOTED.findAll(message).map { it.groupValues[1] }.toList() to (" or '" in message)
        }

        assertThat(forms("\"adr\"")).matches { [found, joined] -> found.single().startsWith("ADR-") && !joined }
        assertThat(forms("\"doc\"")).matches { [found, joined] -> ".md#" in found.single() && !joined }
        assertThat(forms("\"external\""))
            .matches { [found, joined] -> found.single().startsWith("External: ") && !joined }
        assertThat(forms("\"adr\", \"doc\"")).matches { [found, joined] -> found.size == 2 && joined }
        assertThat(forms("\"adr\", \"doc\", \"external\"")).matches { [found, joined] -> found.size == 3 && joined }
    }

    @Test
    fun `a reference may name a record of a repository of adr-repositories by any number`() {
        val files =
            mapOf(
                "docs/adr/001-cache.md" to "# Cache\n",
                "a.py" to
                    code(
                        "pi-mattermost ADR-014 the move of a channel",
                        "pi-mattermost ADR 3: the hello",
                        "pi-mail ADR-1 the mail",
                        "pi-mattermost the move",
                        "pi-mattermostADR-1 the move",
                        "pi-mattermost ADR-x the move",
                        "pi-mattermost ADR-12th the move"
                    )
            )
        val toml = "$PYTHON\nadr-directory = \"docs/adr\"\nadr-repositories = [\"pi-mattermost\", \"pi.mail\"]\n"

        assertThat(lines(files, toml)).containsExactly(5, 7, 9, 11, 13)
        assertThat(lines(files, "$PYTHON\nadr-directory = \"docs/adr\"\n")).containsExactly(1, 3, 5, 7, 9, 11, 13)
    }

    @Test
    fun `adr-repositories applies only where the references include adr`() {
        val files = mapOf("a.py" to code("pi-mattermost ADR-14 the move"))
        val toml = "[comments]\nlanguages = [\"python\"]\nreferences = [\"doc\"]\n$REPOSITORIES"

        val message = issues(files, toml).single().message

        assertThat(message).doesNotContain("<repository> ADR-")
    }

    @Test
    fun `the message on a comment that is no reference names the form of a record of another repository`() {
        val toml = "$PYTHON\n$REPOSITORIES"

        val message = issues(mapOf("a.py" to code("The cache holds the prices.")), toml).single().message

        assertThat(QUOTED.findAll(message).map { it.groupValues[1] }.toList())
            .anyMatch { it.startsWith("<repository> ADR-") }
            .hasSize(4)
    }

    @Test
    fun `a name of adr-repositories that is not one word fails the check`() {
        val toml = "$PYTHON\nadr-repositories = [\"pi-mattermost\", \"pi mattermost\"]\n"

        val found = result(mapOf("a.py" to code("pi-mattermost ADR-14 the move")), toml)

        assertThat(found.failures.single()).startsWith("[invalid-setting] ").contains("\"pi mattermost\"")
    }

    private companion object {
        val QUOTED = Regex("'([^']*)'")
        const val PYTHON = "[comments]\nlanguages = [\"python\"]\nreferences = [\"adr\", \"doc\", \"external\"]"
        const val REPOSITORIES = "adr-repositories = [\"pi-mattermost\"]\n"
    }
}

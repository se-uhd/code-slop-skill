package de.seuhd.codeslop.cli.checks.comments

import de.seuhd.codeslop.cli.check.CheckRequest
import de.seuhd.codeslop.cli.check.CheckTarget
import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.checks.CommentCheck
import de.seuhd.codeslop.cli.checks.testing.GitRepository
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/** The pointer forms for `comment-is-a-pointer` in the folder layouts of other repositories. */
class PointerFormsTest {
    @TempDir
    private lateinit var dir: Path
    private var repositories = 0

    private fun violations(
        files: Map<String, String>,
        toml: String
    ): List<Violation> {
        val repository = GitRepository.init(dir.resolve("repo${repositories++}"))
        files.forEach { (path, text) -> repository.write(path, text) }
        val request = CheckRequest(repository.root, Config(Toml.parse(toml)), CheckTarget.Files(emptyList()))
        return CommentCheck().check(request).violations
    }

    private fun lines(
        files: Map<String, String>,
        toml: String
    ): List<Int?> = violations(files, toml).filter { it.path == "a.py" }.map { it.line }

    private fun code(vararg comments: String): String =
        comments.withIndex().joinToString("") { (index, comment) -> "# $comment\nx$index = 1\n" }

    @Test
    fun `a pointer to a document names any Markdown file of the repository that exists, with its anchor`() {
        val files =
            mapOf(
                "doc/design.md" to "# Design\n\n## Cache\n",
                "ARCHITECTURE.md" to "# Architecture\n\n## Cache\n",
                "a.py" to
                    code(
                        "doc/design.md#cache the reason",
                        "ARCHITECTURE.md#cache the reason",
                        "ARCHITECTURE.md the overview",
                        "doc/design.md#missing the reason",
                        "doc/missing.md the reason",
                        "../outside.md the reason"
                    )
            )

        val toml = "[comments]\nlanguages = [\"python\"]\npointers = [\"doc\"]\n"

        assertThat(lines(files, toml)).containsExactly(7, 9, 11)
    }

    @Test
    fun `an ADR pointer takes a hyphen or a space and any number of digits, and names a record by its number`() {
        val files =
            mapOf(
                "docs/adr/001-cache.md" to "# Cache\n",
                "a.py" to
                    code("ADR-001 the cache", "ADR-1 the cache", "ADR 1: the cache", "ADR-0001 the cache", "ADR-2 x")
            )

        assertThat(lines(files, "$PYTHON\nadr-directory = \"docs/adr\"\n")).containsExactly(9)
    }

    @Test
    fun `the records of a folder with numbers of four digits match a pointer with fewer digits`() {
        val files = mapOf("docs/decisions/0001-cache.md" to "# Cache\n", "a.py" to code("ADR-1 the cache", "ADR-12 x"))

        assertThat(lines(files, "$PYTHON\nadr-directory = \"docs/decisions\"\n")).containsExactly(3)
    }

    @Test
    fun `without adr-directory, the first folder of decision records that exists holds the records`() {
        val pointers = code("ADR-1 the first", "ADR-2 the second")
        val both = mapOf("docs/adr/001-a.md" to "# A\n", "doc/adr/002-b.md" to "# B\n", "a.py" to pointers)
        val doc = mapOf("doc/adr/002-b.md" to "# B\n", "a.py" to pointers)
        val decisions = mapOf("docs/decisions/0002-b.md" to "# B\n", "a.py" to pointers)
        val older = mapOf("doc/decisions/0002-b.md" to "# B\n", "a.py" to pointers)

        assertThat(lines(both, PYTHON)).containsExactly(3)
        assertThat(lines(doc, PYTHON)).containsExactly(1)
        assertThat(lines(decisions, PYTHON)).containsExactly(1)
        assertThat(lines(older, PYTHON)).containsExactly(1)
    }

    @Test
    fun `without adr-directory and without a folder of decision records, the message names the key`() {
        val found = violations(mapOf("a.py" to code("ADR-1 the cache")), PYTHON)

        assertThat(found.map { it.line }).containsExactly(1)
        assertThat(found.single().message).contains("[comments] adr-directory")
    }

    @Test
    fun `external-prefix sets the form of an external constraint, and the message names that form`() {
        val comments = code("See: https://example.org/x The client cuts the line.", "External: https://example.org/x y")

        val own = violations(mapOf("a.py" to comments), "$PYTHON\nexternal-prefix = \"See: \"\n")
        val default = violations(mapOf("a.py" to comments), PYTHON)

        assertThat(own.map { it.line }).containsExactly(3)
        assertThat(own.single().message).contains("See: ")
        assertThat(default.map { it.line }).containsExactly(1)
    }

    @Test
    fun `a comment that is no pointer names the forms of the pointers that the repository allows`() {
        fun forms(pointers: String): Pair<List<String>, Boolean> {
            val toml = "[comments]\nlanguages = [\"python\"]\npointers = [$pointers]"
            val message = violations(mapOf("a.py" to code("The cache holds the prices.")), toml).single().message
            return QUOTED.findAll(message).map { it.groupValues[1] }.toList() to (" or '" in message)
        }

        assertThat(forms("\"adr\"")).matches { (found, joined) -> found.single().startsWith("ADR-") && !joined }
        assertThat(forms("\"doc\"")).matches { (found, joined) -> ".md#" in found.single() && !joined }
        assertThat(forms("\"external\""))
            .matches { (found, joined) -> found.single().startsWith("External: ") && !joined }
        assertThat(forms("\"adr\", \"doc\"")).matches { (found, joined) -> found.size == 2 && joined }
        assertThat(forms("\"adr\", \"doc\", \"external\"")).matches { (found, joined) -> found.size == 3 && joined }
    }

    private companion object {
        val QUOTED = Regex("'([^']*)'")
        const val PYTHON = "[comments]\nlanguages = [\"python\"]\npointers = [\"adr\", \"doc\", \"external\"]"
    }
}

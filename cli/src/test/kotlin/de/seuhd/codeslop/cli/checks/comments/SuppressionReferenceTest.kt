package de.seuhd.codeslop.cli.checks.comments

import de.seuhd.codeslop.cli.check.CheckRequest
import de.seuhd.codeslop.cli.check.CheckTarget
import de.seuhd.codeslop.cli.checks.CommentCheck
import de.seuhd.codeslop.cli.checks.testing.GitRepository
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/** How `short-reference` counts the lines of a reference that has a suppression comment on its first line. */
class SuppressionReferenceTest {
    @TempDir
    private lateinit var dir: Path

    private fun check(
        code: String,
        referenceLines: String
    ): List<String> {
        val repository = GitRepository.init(dir.resolve("repo"))
        repository.write("docs/adr/001-a-decision.md", "# A decision\n")
        repository.write("src/a.ts", code)
        val toml =
            "[comments]\nlanguages = [\"typescript\"]\n$referenceLines\n\n[suppressions]\nafter = ['ADR-\\d{3} ']\n"
        val request = CheckRequest(repository.root, Config(Toml.parse(toml)), CheckTarget.Files(emptyList()))
        return CommentCheck().check(request).issues.map {
            "${it.line} ${it.kind}"
        }
    }

    @Test
    fun `with one line per reference, two or three lines pass when the first is a suppression comment`() {
        val code =
            "// ADR-001 code-slop: allow neverfail-test the fake\n// answers late\nconst a = 1;\n\n" +
                "// ADR-001 code-slop: allow neverfail-test the fake\n// answers\n// late\nconst b = 2;\n"

        assertThat(check(code, ONE)).isEmpty()
    }

    @Test
    fun `with one line per reference, two lines fail without a suppression comment, and four lines fail`() {
        val code =
            "// ADR-001 the fake\n// answers late\nconst a = 1;\n\n" +
                "// ADR-001 code-slop: allow neverfail-test the fake\n// answers\n// late\n// on purpose\n" +
                "const b = 2;\n\n// ADR-001 the fake\n// answers\n// late\n// on purpose\nconst c = 3;\n"

        assertThat(
            check(code, ONE)
        ).containsExactly(
            "1 long-reference",
            "5 long-reference",
            "11 long-reference"
        )
    }

    @Test
    fun `with three lines per reference, a reference of four lines fails with a suppression comment too`() {
        val code =
            "// ADR-001 code-slop: allow neverfail-test the fake\n// answers late\nconst a = 1;\n\n" +
                "// ADR-001 code-slop: allow neverfail-test the fake\n// answers\n// late\n// on purpose\n" +
                "const b = 2;\n"

        assertThat(check(code, "max-reference-lines = 3")).containsExactly("5 long-reference")
    }

    private companion object {
        const val ONE = "reference-lines = \"one\""
    }
}

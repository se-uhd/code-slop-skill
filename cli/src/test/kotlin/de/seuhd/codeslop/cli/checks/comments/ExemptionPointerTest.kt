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

/** How `short-pointer` counts the lines of a pointer that has an exemption comment on its first line. */
class ExemptionPointerTest {
    @TempDir
    private lateinit var dir: Path

    private fun check(
        code: String,
        pointerLines: String
    ): List<String> {
        val repository = GitRepository.init(dir.resolve("repo"))
        repository.write("docs/adr/001-a-decision.md", "# A decision\n")
        repository.write("src/a.ts", code)
        val toml =
            "[comments]\nlanguages = [\"typescript\"]\n$pointerLines\n\n[exemptions]\nafter = ['ADR-\\d{3} ']\n"
        val request = CheckRequest(repository.root, Config(Toml.parse(toml)), CheckTarget.Files(emptyList()))
        return CommentCheck().check(request).violations.map {
            "${it.line} ${it.message.substringAfterLast('(').removeSuffix(").")}"
        }
    }

    @Test
    fun `with one line per pointer, a pointer of two or three lines passes when its first line is an exemption`() {
        val code =
            "// ADR-001 code-slop: allow always-passing-test the fake\n// answers late\nconst a = 1;\n\n" +
                "// ADR-001 code-slop: allow always-passing-test the fake\n// answers\n// late\nconst b = 2;\n"

        assertThat(check(code, ONE)).isEmpty()
    }

    @Test
    fun `with one line per pointer, a pointer of two lines fails without an exemption, and one of four lines fails`() {
        val code =
            "// ADR-001 the fake\n// answers late\nconst a = 1;\n\n" +
                "// ADR-001 code-slop: allow always-passing-test the fake\n// answers\n// late\n// on purpose\n" +
                "const b = 2;\n\n// ADR-001 the fake\n// answers\n// late\n// on purpose\nconst c = 3;\n"

        assertThat(check(code, ONE)).containsExactly("1 short-pointer", "5 short-pointer", "11 short-pointer")
    }

    @Test
    fun `with three lines per pointer, a pointer of four lines fails with an exemption comment too`() {
        val code =
            "// ADR-001 code-slop: allow always-passing-test the fake\n// answers late\nconst a = 1;\n\n" +
                "// ADR-001 code-slop: allow always-passing-test the fake\n// answers\n// late\n// on purpose\n" +
                "const b = 2;\n"

        assertThat(check(code, "max-pointer-lines = 3")).containsExactly("5 short-pointer")
    }

    private companion object {
        const val ONE = "pointer-lines = \"one\""
    }
}

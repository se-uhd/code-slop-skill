package de.seuhd.codeslop.cli

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.support.Repository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path

/**
 * The subcommands for the writing rules. `writing` reports the findings in files and commits, and `glossary` lists and
 * checks the terms of a glossary. `tropes` prints the trope catalog, and `writing-rules` writes or checks the copy of
 * the ai-slop rules.
 */
class WritingCliTest {
    @TempDir
    lateinit var work: Path

    private val out = ByteArrayOutputStream()
    private val err = ByteArrayOutputStream()

    private fun run(
        vararg args: String,
        dir: Path = work
    ): Int {
        val terminal = Terminal(PrintStream(out), PrintStream(err), dir, ByteArrayInputStream(ByteArray(0)))
        return Cli(terminal).run(args.toList())
    }

    @Test
    fun `writing prints the findings of the files and the commits, with the candidates on request`() {
        val repository = Repository(work.resolve("repo"))
        repository.write("src/Main.kt", "// Utilizes the cache\nfun main() = 1\n")
        repository.write("README.md", "Fast. Simple. Tested.\n")
        repository.write("copy/Notes.kt", "// Utilizes the cache\n")
        repository.write(
            "code-slop.toml",
            "[writing]\nexclude = [{ path = \"copy/**\", reason = \"a copy of the notes\" }]\n"
        )
        repository.commit("fix: keep the cache\n\n- This commit keeps the cache")

        assertThat(
            run("writing", "--root", repository.root.toString(), "--range", "HEAD", "--max-count", "1")
        ).isEqualTo(0)
        val lines = out.toString().lines().filter { it.isNotBlank() }
        assertThat(
            lines
        ).anyMatch {
            it.startsWith(
                "src/Main.kt:1:"
            ) && "(no-inflated-verbs:" in it
        }.anyMatch { it.startsWith("commit ") }
        assertThat(lines).noneMatch { it.endsWith("[candidate]") }.noneMatch { it.startsWith("copy/") }
        assertThat(err.toString()).contains("copy/**", "a copy of the notes")
        out.reset()
        assertThat(run("writing", "--candidates", "--kinds", "doc", "README.md", dir = repository.root)).isEqualTo(0)
        assertThat(
            out.toString().lines().filter { it.isNotBlank() }
        ).singleElement().matches { it.endsWith("[candidate]") }
        assertThat(run("writing", "--kinds", "prose", dir = repository.root)).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(
            run("writing", "--as", "prose", "README.md", dir = repository.root)
        ).isEqualTo(CheckResult.EXIT_FAILURE)
        out.reset()
        assertThat(run("writing", "--as", "post", "--candidates", "README.md", dir = repository.root)).isEqualTo(0)
        assertThat(out.toString()).contains("(no-punchy-fragments:")
        assertThat(run("writing", "--max-count", "many", dir = repository.root)).isEqualTo(CheckResult.EXIT_FAILURE)
    }

    @Test
    fun `glossary lists the terms, checks them, and reads its number of uses`() {
        val repository = Repository(work.resolve("repo"))
        repository.write(
            "GLOSSARY.md",
            "# Glossary\n\n## Vocabulary to avoid\n\n| Avoid | Use instead | Scope and reason |\n|---|---|---|\n" +
                "| hatch | exemption | Retired. |\n"
        )
        repository.write("README.md", "A hatch.\n")

        assertThat(run("glossary", "--root", repository.root.toString())).isEqualTo(0)
        assertThat(out.toString()).startsWith("term\t")
        assertThat(err.toString()).isEmpty()
        repository.write("GLOSSARY.md", "# Glossary\n\n| Word | Note |\n|---|---|\n| a | b |\n")
        assertThat(run("glossary", "--check", "--root", repository.root.toString())).isEqualTo(0)
        assertThat(err.toString()).startsWith("code-slop glossary: GLOSSARY.md:3: ")
        err.reset()
        repository.write(
            "GLOSSARY.md",
            "# Glossary\n\n## Vocabulary to avoid\n\n| Avoid | Use instead | Scope and reason |\n|---|---|---|\n" +
                "| hatch | exemption | Retired. |\n"
        )
        assertThat(
            run("glossary", "--check", "--root", repository.root.toString())
        ).isEqualTo(CheckResult.EXIT_VIOLATIONS)
        assertThat(
            run("glossary", "--check", "--exclude", "README.md", "--root", repository.root.toString())
        ).isEqualTo(0)
        assertThat(
            run("glossary", "--min-uses", "x", "--root", repository.root.toString())
        ).isEqualTo(CheckResult.EXIT_FAILURE)
    }

    @Test
    fun `tropes does not take an argument but --file, and writing-rules needs the source`() {
        assertThat(run("tropes", "extra")).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(err.toString()).startsWith("code-slop tropes:")
        assertThat(run("writing-rules", "--root", work.toString())).isEqualTo(CheckResult.EXIT_FAILURE)
        Files.createDirectories(work.resolve("config"))
        Files.writeString(work.resolve("config/writing-rules.toml"), "[source]\nversion = '2026-11'\ntarget = 'out'\n")
        assertThat(run("writing-rules", "--check", "--root", work.toString(), "--source", work.toString())).isEqualTo(0)
        assertThat(run("writing-rules", "--root", work.toString(), "--source", work.toString())).isEqualTo(0)
    }
}

package de.seuhd.codeslop.cli.checks

import de.seuhd.codeslop.cli.check.CheckRequest
import de.seuhd.codeslop.cli.check.CheckTarget
import de.seuhd.codeslop.cli.checks.testing.Fixture
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

/**
 * Compares `check-markdown` under the settings of pi-mail with `scripts/repo/check-markdown.mjs` of pi-mail on the same
 * files. `expected-old.txt` holds the file and the line of each violation that the old check printed, and each setting
 * changes the result when it is missing.
 */
class PiMailParityTest {
    @TempDir
    private lateinit var dir: Path

    private var runs = 0
    private val expected = Fixture.text(FIXTURE, "expected-old.txt").lines().filter { it.isNotEmpty() }

    /** The violations with the [toml] and the limits file without the [limits] keys. */
    private fun check(
        vararg limits: String,
        toml: String = Fixture.text(FIXTURE, "code-slop.toml")
    ): List<String> {
        val repository = Fixture.copy(FIXTURE, dir.resolve("run-${runs++}"))
        val file = repository.root.resolve("config/limits.yml")
        Files.writeString(file, Fixture.without(Files.readString(file), *limits))
        val request = CheckRequest(repository.root, Config(Toml.parse(toml)), CheckTarget.Files(emptyList()))
        return Fixture.locations(MarkdownCheck().check(request).violations)
    }

    @Test
    fun `the Markdown files fail as in the old check of pi-mail`() {
        assertThat(check()).isEqualTo(expected)
    }

    @Test
    fun `each setting of the limits file restores a rule of pi-mail`() {
        val keys = listOf("maxLinesTogether", "lineLength: false", "sectionOrder", "versionText", "maxBulletSentences")

        assertThat(keys.filter { check(it) == expected }).isEmpty()
    }

    @Test
    fun `each setting of the Markdown table restores a rule of pi-mail`() {
        val toml = Fixture.text(FIXTURE, "code-slop.toml")
        val keys = listOf("preface-is-section", "line-length-skips-single-words")

        assertThat(keys.filter { check(toml = Fixture.without(toml, it)) == expected }).isEmpty()
    }

    private companion object {
        const val FIXTURE = "pi-mail/markdown"
    }
}

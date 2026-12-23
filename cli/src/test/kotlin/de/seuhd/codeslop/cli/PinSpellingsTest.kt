package de.seuhd.codeslop.cli

import de.seuhd.codeslop.cli.support.finish
import de.seuhd.codeslop.cli.util.sha256
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Files
import java.nio.file.Path

/**
 * The readers of the `http:code-slop-cli` pin accept each TOML spelling of an inline table: the regular expression
 * `pin` in `docs/consumers/install.md`, and `scripts/update-consumer.py`.
 */
class PinSpellingsTest {
    @TempDir
    lateinit var work: Path

    private val checkout: Path = Path.of(System.getProperty("user.dir")).parent

    private val spellings =
        mapOf(
            "double" to "\"http:code-slop-cli\" = { version = \"2026-10\", url = \"$URL\", checksum = \"$SUM\" }",
            "single" to "'http:code-slop-cli' = { version = '2026-10', url = '$URL', checksum = '$SUM' }",
            "url-first" to "\"http:code-slop-cli\" = { url = \"$URL\", version = \"2026-10\", checksum = \"$SUM\" }",
            "no-blanks" to "\"http:code-slop-cli\" = {version=\"2026-10\", url=\"$URL\", checksum=\"$SUM\"}"
        )

    @ParameterizedTest
    @ValueSource(strings = ["double", "single", "url-first", "no-blanks"])
    fun `the regular expression of the documents reads the version of every spelling`(spelling: String) {
        val patterns =
            listOf("docs/consumers/install.md").map {
                Regex(DOCUMENTED.find(Files.readString(checkout.resolve(it)))!!.groupValues[1])
            }

        assertThat(patterns.map { it.find(spellings.getValue(spelling))?.groupValues?.get(1) })
            .containsExactly("2026-10")
    }

    @ParameterizedTest
    @ValueSource(strings = ["double", "single", "url-first", "no-blanks"])
    fun `update-consumer sets the checksum of the jar in every spelling`(spelling: String) {
        val repository = Files.createDirectories(work.resolve("repo"))
        Files.writeString(repository.resolve("mise.toml"), "[tools]\n${spellings.getValue(spelling)}\n")
        val jar = Files.createDirectories(work.resolve("release/2026-10")).resolve("code-slop-cli-2026-10.jar")
        Files.writeString(jar, "the bytes of the jar")
        val script = checkout.resolve("scripts/update-consumer.py").toString()

        val ended =
            ProcessBuilder(
                "python3",
                "-I",
                script,
                repository.toString(),
                work.resolve("release").toString(),
                "--no-install"
            ).redirectErrorStream(true)
                .finish(TIMEOUT)

        assertThat(ended.code).describedAs(ended.output).isZero()
        assertThat(ended.output.lines()).contains("code-slop-cli 2026-10 sha256:${sha256(jar)}")
        assertThat(repository.resolve("mise.toml")).content().contains("sha256:${sha256(jar)}")
    }

    private companion object {
        const val URL = "https://example.org/{{ version }}/code-slop-cli-{{ version }}.jar"
        const val TIMEOUT = 30L
        val SUM = "sha256:" + "0".repeat(64)
        val DOCUMENTED = Regex("val pin = Regex\\(\"\"\"(.*?)\"\"\"\\)")
    }
}

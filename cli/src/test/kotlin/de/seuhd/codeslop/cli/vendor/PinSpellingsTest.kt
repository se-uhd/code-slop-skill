package de.seuhd.codeslop.cli.vendor

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/**
 * The readers of the pin of `http:code-slop-cli` accept the spellings that [JarPin] accepts: the regular expression
 * `pin` of `docs/design.md` and `models/README.md`, and `scripts/update-consumer.py`.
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
    fun `JarPin and the regular expression of the documents read the version of every spelling`(spelling: String) {
        Files.writeString(work.resolve("mise.toml"), "[tools]\n${spellings.getValue(spelling)}\n")
        val jar = Files.writeString(work.resolve("code-slop-cli-2026-11.jar"), "the bytes of the jar")
        val patterns =
            listOf("docs/design.md", "models/README.md").map {
                Regex(DOCUMENTED.find(Files.readString(checkout.resolve(it)))!!.groupValues[1])
            }

        assertThat(JarPin(work, jar).violations("2026-11").single().message).contains("2026-10")
        assertThat(patterns.map { it.find(spellings.getValue(spelling))?.groupValues?.get(1) })
            .containsExactly("2026-10", "2026-10")
    }

    @ParameterizedTest
    @ValueSource(strings = ["double", "single", "url-first", "no-blanks"])
    fun `update-consumer sets the checksum of the jar in every spelling`(spelling: String) {
        val repository = Files.createDirectories(work.resolve("repo"))
        Files.writeString(repository.resolve("mise.toml"), "[tools]\n${spellings.getValue(spelling)}\n")
        val jar = Files.createDirectories(work.resolve("release/2026-10")).resolve("code-slop-cli-2026-10.jar")
        Files.writeString(jar, "the bytes of the jar")
        val script = checkout.resolve("scripts/update-consumer.py").toString()

        val process =
            ProcessBuilder(
                "python3",
                "-I",
                script,
                repository.toString(),
                work.resolve("release").toString(),
                "--no-vendor"
            ).redirectErrorStream(true)
                .start()
        val output = process.inputStream.bufferedReader().readText()

        assertThat(process.waitFor(TIMEOUT, TimeUnit.SECONDS)).isTrue()
        assertThat(process.exitValue()).describedAs(output).isZero()
        assertThat(repository.resolve("mise.toml")).content().contains("sha256:${JarPin.sha256(jar)}")
    }

    private companion object {
        const val URL = "https://example.org/{{ version }}/code-slop-cli-{{ version }}.jar"
        const val TIMEOUT = 30L
        val SUM = "sha256:" + "0".repeat(64)
        val DOCUMENTED = Regex("val pin = Regex\\(\"\"\"(.*?)\"\"\"\\)")
    }
}

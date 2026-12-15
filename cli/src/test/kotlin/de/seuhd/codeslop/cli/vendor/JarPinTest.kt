package de.seuhd.codeslop.cli.vendor

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Files
import java.nio.file.Path

class JarPinTest {
    @TempDir
    lateinit var root: Path

    private val jar by lazy { Files.writeString(root.resolve("code-slop-cli-2026-11.jar"), "the bytes of the jar") }

    private fun pin(
        version: String,
        checksum: String
    ) = Files.writeString(
        root.resolve("mise.toml"),
        "[tools]\njava = 'temurin-25'\n\"http:code-slop-cli\" = { version = \"$version\", " +
            "url = \"https://example.org/{{ version }}.jar\", checksum = \"sha256:$checksum\" }\n"
    )

    @Test
    fun `the jar of the pinned version and checksum passes`() {
        pin("2026-11", JarPin.sha256(jar))

        assertThat(JarPin(root, jar).violations("2026-11")).isEmpty()
    }

    @Test
    fun `a jar that stayed installed after the checksum changed fails with the command that reinstalls it`() {
        pin("2026-11", "0".repeat(64))

        val violations = JarPin(root, jar).violations("2026-11")

        assertThat(violations).singleElement().satisfies({
            assertThat(it.path).isEqualTo("mise.toml")
            assertThat(it.message).contains(JarPin.sha256(jar)).contains("mise uninstall http:code-slop-cli@2026-11")
        })
    }

    @Test
    fun `a jar of another version fails`() {
        pin("2026-12", JarPin.sha256(jar))

        assertThat(JarPin(root, jar).violations("2026-11")).singleElement().satisfies({
            assertThat(it.message).contains("2026-12").contains("2026-11")
        })
    }

    @Test
    fun `classes from a directory and a repository without a pin pass`() {
        assertThat(JarPin(root, jar).violations("2026-11")).isEmpty()

        pin("2026-12", "0".repeat(64))

        assertThat(JarPin(root, null).violations("2026-11")).isEmpty()
    }

    @ParameterizedTest
    @ValueSource(strings = [".mise.toml", ".config/mise.toml", ".config/mise/config.toml", "table"])
    fun `reads the pin from each configuration file of mise, also as a table of its own`(spelling: String) {
        val table = "[tools.\"http:code-slop-cli\"]\nversion = \"2026-12\"\nchecksum = \"sha256:${"0".repeat(64)}\"\n"
        val path = if (spelling == "table") "mise.toml" else spelling
        val text = if (spelling == "table") table else "[tools]\n\"http:code-slop-cli\" = \"2026-12\"\n"
        Files.createDirectories(root.resolve(path).parent)
        Files.writeString(root.resolve(path), text)

        assertThat(JarPin(root, jar).violations("2026-11")).singleElement().satisfies({
            assertThat(it.path).isEqualTo(path)
            assertThat(it.message).contains("2026-12")
        })
    }

    @Test
    fun `a configuration of mise that is no TOML fails, because the pin is unknown`() {
        Files.writeString(root.resolve("mise.toml"), "[tools\n\"http:code-slop-cli\" = \"2026-11\"\n")

        assertThat(JarPin(root, jar).violations("2026-11")).singleElement().satisfies({
            assertThat(it.path).isEqualTo("mise.toml")
        })
    }

    @Test
    fun `compares the checksum of a table of its own, and ignores a checksum of another algorithm`() {
        val sum = JarPin.sha256(jar)
        val table = { checksum: String ->
            "[tools.\"http:code-slop-cli\"]\nversion = \"2026-11\"\nchecksum = \"$checksum\"\n"
        }

        val results =
            listOf("sha256:$sum", "sha256:${"0".repeat(64)}", "blake3:${"0".repeat(64)}").map { checksum ->
                Files.writeString(root.resolve("mise.toml"), table(checksum))
                JarPin(root, jar).violations("2026-11").size
            }

        assertThat(results).containsExactly(0, 1, 0)
    }

    @Test
    fun `does not find a running jar in the tests, which load the classes from a directory`() {
        assertThat(JarPin.running()).isNull()
    }
}

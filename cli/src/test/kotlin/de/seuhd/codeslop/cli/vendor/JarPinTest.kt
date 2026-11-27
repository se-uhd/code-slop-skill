package de.seuhd.codeslop.cli.vendor

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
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
}

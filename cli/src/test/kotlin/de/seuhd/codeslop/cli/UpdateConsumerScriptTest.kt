package de.seuhd.codeslop.cli

import de.seuhd.codeslop.cli.support.finish
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Files
import java.nio.file.Path

/**
 * `scripts/update-consumer.py <repository> <release directory>` without `--no-install`, with a stub of `java` on the
 * `PATH` that records its arguments, copies `mise.toml`, and exits with the code that a test gives it.
 */
class UpdateConsumerScriptTest {
    @TempDir
    lateinit var work: Path

    private val script: Path = Path.of(System.getProperty("user.dir")).parent.resolve("scripts/update-consumer.py")

    private val repository: Path get() = work.resolve("repo")

    private val jar: Path get() = work.resolve("release/2026-10/code-slop-cli-2026-10.jar")

    private val calls: Path get() = work.resolve("calls")

    private val pinAtCall: Path get() = work.resolve("mise-at-call.toml")

    private fun run(
        javaExit: Int,
        file: String = "mise.toml"
    ): Int {
        val config = repository.resolve(file)
        Files.createDirectories(config.parent)
        Files.writeString(
            config,
            "[tools]\n\"http:code-slop-cli\" = { version = \"2026-10\", url = \"https://example.org/a.jar\", " +
                "checksum = \"sha256:${"0".repeat(SHA256_LENGTH)}\" }\n"
        )
        Files.createDirectories(jar.parent)
        Files.writeString(jar, "the bytes of the jar")
        val java = Files.createDirectories(work.resolve("bin")).resolve("java")
        Files.writeString(
            java,
            $$"#!/bin/sh\nprintf '%s\\n' \"$@\" > \"$CALLS\"\ncp \"$PIN\" \"$PIN_AT_CALL\"\nexit $$javaExit\n"
        )
        java.toFile().setExecutable(true)
        val release = work.resolve("release").toString()
        return ProcessBuilder("python3", "-I", script.toString(), repository.toString(), release)
            .redirectErrorStream(true)
            .apply {
                environment()["PATH"] = "${java.parent}:${System.getenv("PATH")}"
                environment()["CALLS"] = calls.toString()
                environment()["PIN"] = config.toString()
                environment()["PIN_AT_CALL"] = pinAtCall.toString()
            }.finish(TIMEOUT_SECONDS)
            .code
    }

    @ParameterizedTest
    @ValueSource(strings = ["mise.toml", ".config/code-slop/mise.toml"])
    fun `runs install-vendored-copy of the jar of the pinned release in the repository after it sets the checksum`(
        file: String
    ) {
        val exit = run(javaExit = 0, file)

        assertThat(exit).isZero()
        assertThat(Files.readAllLines(calls))
            .containsExactly("-jar", jar.toString(), "install-vendored-copy", "--root", repository.toString())
        assertThat(repository.resolve(file)).content().doesNotContain("0".repeat(SHA256_LENGTH))
        assertThat(pinAtCall).hasSameTextualContentAs(repository.resolve(file))
    }

    @Test
    fun `fails when install-vendored-copy fails`() {
        val exit = run(javaExit = 2)

        assertThat(exit).isEqualTo(1)
        assertThat(Files.readAllLines(calls)).contains("install-vendored-copy")
    }

    private companion object {
        const val TIMEOUT_SECONDS = 30L
        const val SHA256_LENGTH = 64
    }
}

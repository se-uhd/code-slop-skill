package de.seuhd.codeslop.cli

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.TimeUnit

/** `scripts/check-models.sh` names the jar of TLC that it misses, also when `mise where` fails. */
class CheckModelsScriptTest {
    @TempDir
    lateinit var work: Path

    private val script: Path = Path.of(System.getProperty("user.dir")).parent.resolve("scripts/check-models.sh")

    @Test
    fun `names the missing jar of TLC when mise cannot name its directory`() {
        val bin = Files.createDirectories(work.resolve("bin"))
        Files.writeString(bin.resolve("mise"), "#!/bin/sh\nexit 1\n")
        Files.setPosixFilePermissions(bin.resolve("mise"), PosixFilePermissions.fromString("rwxr-xr-x"))
        val process =
            ProcessBuilder("sh", script.toString())
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .apply {
                    environment().clear()
                    environment()["PATH"] = "$bin:/usr/bin:/bin"
                    environment()["HOME"] = work.toString()
                    environment()["MISE_DATA_DIR"] = Files.createDirectories(work.resolve("data")).toString()
                }.start()
        val finished = process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        val stderr = process.errorStream.bufferedReader().readText()

        assertThat(finished).isTrue()
        assertThat(process.exitValue()).isEqualTo(1)
        assertThat(stderr).contains("tla2tools.jar")
    }

    private companion object {
        const val TIMEOUT_SECONDS = 60L
    }
}

package de.seuhd.codeslop.cli

import de.seuhd.codeslop.cli.support.finish
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions

/**
 * `scripts/check-models.sh` names the missing TLC jar, also when `mise where` fails, and the description of the Gradle
 * task that runs it names the models that it checks.
 */
class CheckModelsScriptTest {
    @TempDir
    lateinit var work: Path

    private val script: Path = Path.of(System.getProperty("user.dir")).parent.resolve("scripts/check-models.sh")

    @Test
    fun `names the missing jar of TLC when mise cannot name its directory`() {
        val bin = Files.createDirectories(work.resolve("bin"))
        Files.writeString(bin.resolve("mise"), "#!/bin/sh\nexit 1\n")
        Files.setPosixFilePermissions(bin.resolve("mise"), PosixFilePermissions.fromString("rwxr-xr-x"))
        val ended =
            ProcessBuilder("sh", script.toString())
                .apply {
                    environment().clear()
                    environment()["PATH"] = "$bin:/usr/bin:/bin"
                    environment()["HOME"] = work.toString()
                    environment()["MISE_DATA_DIR"] = Files.createDirectories(work.resolve("data")).toString()
                }.finish(TIMEOUT_SECONDS)

        assertThat(ended.code).isEqualTo(1)
        assertThat(ended.error).contains("tla2tools.jar")
        assertThat(ended.output).isEmpty()
    }

    @Test
    fun `names each TLA+ model of the test sources in the description of the Gradle task that checks them`() {
        val cli = Path.of(System.getProperty("user.dir"))
        val models =
            Files.list(cli.resolve("src/test/tla")).use { files ->
                files.map { it.fileName.toString() }.filter { it.endsWith(".tla") }.toList()
            }
        val task = Files.readString(cli.resolve("build.gradle.kts")).substringAfter("register<Exec>(\"checkModels\")")

        val description = checkNotNull(DESCRIPTION.find(task)).groupValues[1]
        val named = MODEL.findAll(description).map { it.value }.toList()

        assertThat(models).isNotEmpty()
        assertThat(named).containsExactlyInAnyOrderElementsOf(models)
    }

    private companion object {
        const val TIMEOUT_SECONDS = 60L
        val DESCRIPTION = Regex("description = \"([^\"]*)\"")
        val MODEL = Regex("\\w+\\.tla")
    }
}

package de.seuhd.codeslop.models.statechart

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.createParentDirectories
import kotlin.io.path.writeText

/** Prints the path of tla2tools.jar, so that a test can run the lookup in a separate JVM with its own environment. */
object PrintTla2tools {
    /** Prints the result of [tla2tools]. */
    @JvmStatic
    fun main(args: Array<String>) = println(tla2tools())
}

class Tla2toolsTest {
    @Test
    fun `tla2tools finds the jar that mise installed for the version in mise_toml without mise on the PATH`(
        @TempDir dir: Path
    ) {
        val project = dir.resolve("repo/models").createDirectories()
        dir.resolve("repo/mise.toml").writeText("[tools]\n'http:tla2tools' = { version = '9.9.9', url = 'u' }\n")
        val home = dir.resolve("home")
        val jar = home.resolve(".local/share/mise/installs/http-tla2tools/9.9.9/tla2tools.jar")
        jar.createParentDirectories().writeText("")
        val classpath = System.getProperty("java.class.path")
        val command = listOf(javaCommand(), "-cp", classpath, PrintTla2tools::class.java.name)
        val builder = ProcessBuilder(command).directory(project.toFile()).redirectErrorStream(true)
        builder.environment().apply {
            clear()
            put("HOME", "$home")
            put("PATH", "/usr/bin:/bin")
        }

        val process = builder.start()
        val output = process.inputStream.bufferedReader().readText()

        assertThat(process.waitFor()).describedAs(output).isZero()
        assertThat(output.trim()).isEqualTo("$jar")
    }

    @Test
    fun `tla2tools asks mise where the jar is when no data directory of mise holds the pinned version`(
        @TempDir dir: Path
    ) {
        val mise = dir.resolve("mise")
        mise.writeText("#!/bin/sh\necho /opt/tla\n")
        mise.toFile().setExecutable(true)

        assertThat(miseWhereTla2tools(mise.toString())).isEqualTo(Path.of("/opt/tla/tla2tools.jar"))
    }

    @Test
    fun `tla2tools takes the jar of TLA2TOOLS before any other`(
        @TempDir dir: Path
    ) {
        val environment = mapOf("TLA2TOOLS" to "/opt/tlc/tla2tools.jar", "HOME" to "$dir")

        assertThat(tla2tools(environment, dir, mise(dir))).isEqualTo(Path.of("/opt/tlc/tla2tools.jar"))
    }

    @ParameterizedTest
    @ValueSource(strings = ["MISE_DATA_DIR", "XDG_DATA_HOME", "LOCALAPPDATA", "HOME"])
    fun `tla2tools finds the jar of the pinned version in each data directory of mise`(
        variable: String,
        @TempDir dir: Path
    ) {
        val repository = dir.resolve("repo/models").createDirectories()
        dir.resolve("repo/mise.toml").writeText("[tools]\n\"http:tla2tools\" = { version = \"9.9.9\", url = \"u\" }\n")
        val data =
            when (variable) {
                "MISE_DATA_DIR" -> dir.resolve("data")
                "HOME" -> dir.resolve("data/.local/share/mise")
                else -> dir.resolve("data/mise")
            }
        val jar = data.resolve("installs/http-tla2tools/9.9.9/tla2tools.jar")
        jar.createParentDirectories().writeText("")
        val environment = mapOf("HOME" to "${dir.resolve("elsewhere")}", variable to "${dir.resolve("data")}")

        assertThat(tla2tools(environment, repository, mise(dir))).isEqualTo(jar)
    }

    @Test
    fun `tla2tools reads the pin of the nearest mise configuration and asks mise when no data directory holds it`(
        @TempDir dir: Path
    ) {
        val repository = dir.resolve("repo/models").createDirectories()
        dir.resolve("repo/.mise.toml").writeText("[tools]\n'http:tla2tools' = '1.2.3'\n")
        dir.resolve("mise.toml").writeText("[tools]\n'http:tla2tools' = '0.0.1'\n")
        val jar = dir.resolve("home/.local/share/mise/installs/http-tla2tools/1.2.3/tla2tools.jar")
        jar.createParentDirectories().writeText("")
        val home = mapOf("HOME" to "${dir.resolve("home")}")

        assertThat(tla2tools(home, repository, mise(dir))).isEqualTo(jar)
        assertThat(tla2tools(mapOf("HOME" to "${dir.resolve("empty")}"), repository, mise(dir)))
            .isEqualTo(Path.of("/opt/tla/tla2tools.jar"))
        assertThat(tla2tools(home, dir.resolve("repo"), mise(dir))).isEqualTo(jar)
    }

    @Test
    fun `tla2tools asks mise when no mise configuration pins the jar`(
        @TempDir dir: Path
    ) {
        val unpinned = dir.resolve("app").createDirectories()

        assertThat(tla2tools(mapOf("HOME" to "$dir"), unpinned, mise(dir))).isEqualTo(Path.of("/opt/tla/tla2tools.jar"))
    }

    private fun mise(dir: Path): String {
        val mise = dir.resolve("bin/mise")
        mise.createParentDirectories().writeText("#!/bin/sh\necho /opt/tla\n")
        mise.toFile().setExecutable(true)
        return mise.toString()
    }
}

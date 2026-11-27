package de.seuhd.codeslop.models.statechart

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.createParentDirectories
import kotlin.io.path.writeText

/** Prints the path of tla2tools.jar, so that a test can run the lookup in a JVM with an environment of its own. */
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
}

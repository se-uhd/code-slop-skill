package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.vendor.JarPin
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.TimeUnit

/**
 * The runner `code-slop.sh`, which finds Java and the jar that the mise configuration pins in the data directory of
 * mise, without mise on the PATH. A script in place of `java` prints its arguments, so the test needs neither.
 */
class RunnerTest {
    @TempDir
    lateinit var work: Path

    private val runner: Path =
        Path.of(System.getProperty("user.dir")).parent.resolve("plugins/code-slop/hooks/code-slop.sh")
    private val data by lazy { Files.createDirectories(work.resolve("mise")) }
    private val jar by lazy {
        Files.createDirectories(data.resolve("installs/http-code-slop-cli/2026-11"))
        Files.writeString(data.resolve("installs/http-code-slop-cli/2026-11/code-slop-cli-2026-11.jar"), "jar")
    }

    private fun java(
        exitCode: Int,
        home: Path = data.resolve("installs/java/temurin-25"),
        release: String? = null
    ): Path {
        val java = Files.createDirectories(home.resolve("bin")).resolve("java")
        Files.writeString(java, "#!/bin/sh\necho \"java of $home \$*\"\nexit $exitCode\n")
        Files.setPosixFilePermissions(java, PosixFilePermissions.fromString("rwxr-xr-x"))
        release?.let { Files.writeString(home.resolve("release"), "IMPLEMENTOR=\"x\"\nJAVA_VERSION=\"$it\"\n") }
        return home
    }

    private fun pin(checksum: String) =
        "[tools]\njava = 'temurin-25'\n\"http:code-slop-cli\" = { version = \"2026-11\", " +
            "url = \"https://example.org/{{ version }}/code-slop-cli-{{ version }}.jar\", " +
            "checksum = \"sha256:$checksum\" }\n"

    private fun run(
        checksum: String,
        environment: Map<String, String> = emptyMap(),
        path: String = "/usr/bin:/bin",
        config: Pair<String, String> = "mise.toml" to pin(checksum)
    ): Pair<Int, String> {
        val repository = Repository(work.resolve("repo"))
        repository.write(config.first, config.second)
        val copy = repository.root.resolve(".claude/hooks/code-slop.sh")
        Files.createDirectories(copy.parent)
        Files.copy(runner, copy, StandardCopyOption.REPLACE_EXISTING)
        val process =
            ProcessBuilder("/bin/sh", copy.toString(), "check-commit", "--range", "HEAD").redirectErrorStream(true)
        process.environment().apply {
            clear()
            put("PATH", path)
            put("HOME", work.toString())
            put("MISE_DATA_DIR", data.toString())
            putAll(environment)
        }
        val started = process.start()
        val output = started.inputStream.bufferedReader().readText()
        check(started.waitFor(TIMEOUT, TimeUnit.SECONDS))
        return started.exitValue() to output
    }

    @Test
    fun `runs the command with the pinned Java and jar from the data directory and passes its exit code on`() {
        java(exitCode = 2)

        val (code, output) = run(JarPin.sha256(jar))

        assertThat(code).isEqualTo(2)
        assertThat(output).contains("-jar $jar check-commit --range HEAD")
    }

    @Test
    fun `a jar that differs from the pinned checksum gets a note instead of a run`() {
        java(exitCode = 2)
        jar

        val (code, output) = run("0".repeat(SHA256_LENGTH))

        assertThat(code).isEqualTo(1)
        assertThat(output).startsWith("code-slop:").contains("mise uninstall http:code-slop-cli@2026-11")
    }

    @Test
    fun `a jar whose checksum no tool on the PATH computes gets a note instead of a run and exit code 1`() {
        java(exitCode = 2)
        val tools = tools(RUNNER_TOOLS)

        val local = run(JarPin.sha256(jar), path = tools)
        val ci = run(JarPin.sha256(jar), mapOf("CI" to "true"), path = tools)

        assertThat(local.first).isEqualTo(1)
        assertThat(local.second).startsWith("code-slop:").doesNotContain("-jar")
        assertThat(ci.first).isEqualTo(1)
    }

    @Test
    fun `a missing jar gets a note and exit code 1, also outside of CI`() {
        java(exitCode = 0)

        val (code, output) = run("0".repeat(SHA256_LENGTH))

        assertThat(code).isEqualTo(1)
        assertThat(output).startsWith("code-slop:").contains("2026-11").doesNotContain("-jar")
        assertThat(run("0".repeat(SHA256_LENGTH), mapOf("CI" to "true")).first).isEqualTo(1)
    }

    @ParameterizedTest
    @ValueSource(strings = [".mise.toml", ".config/mise.toml", "mise/config.toml", "table"])
    fun `finds the pin in each configuration file of mise, also as a table of its own`(spelling: String) {
        java(exitCode = 0)
        val checksum = JarPin.sha256(jar)
        val table =
            "[tools]\njava = \"temurin-25\" # the LTS\n\n[tools.\"http:code-slop-cli\"]\nversion = \"2026-11\"\n" +
                "url = \"https://example.org/{{ version }}.jar\"\nchecksum = \"sha256:$checksum\"\n"
        val config = if (spelling == "table") "mise.toml" to table else spelling to pin(checksum)

        val (code, output) = run(checksum, config = config)

        assertThat(code).isZero()
        assertThat(output).contains("-jar $jar check-commit")
    }

    @Test
    fun `skips a pinned Java older than Java 17 and runs the Java of JAVA_HOME`() {
        java(exitCode = 0, release = "11.0.2")
        val home = java(exitCode = 2, home = work.resolve("jdk-21"), release = "21.0.8")

        val (code, output) = run(JarPin.sha256(jar), mapOf("JAVA_HOME" to home.toString()))

        assertThat(code).isEqualTo(2)
        assertThat(output).contains("java of $home").contains("-jar $jar")
    }

    @Test
    fun `names each Java that is too old when no Java 17 or later is installed`() {
        java(exitCode = 0, release = "1.8.0_392")
        val old = java(exitCode = 0, home = work.resolve("jdk-11"), release = "11.0.2")

        val path = tools(RUNNER_TOOLS + CHECKSUM_TOOLS)

        val (code, output) = run(JarPin.sha256(jar), mapOf("JAVA_HOME" to old.toString()), path)

        assertThat(code).isEqualTo(1)
        assertThat(output).startsWith("code-slop:").contains("Java 17", "Java 8", "$old/bin/java (Java 11)")
        assertThat(output).doesNotContain("-jar")
    }

    private fun tools(names: List<String>): String {
        val tools = Files.createDirectories(work.resolve("tools-${names.size}"))
        names.forEach { name ->
            listOf("/usr/bin", "/bin").map { Path.of(it, name) }.firstOrNull(Files::isExecutable)?.let {
                Files.createSymbolicLink(tools.resolve(name), it)
            }
        }
        return tools.toString()
    }

    private companion object {
        const val TIMEOUT = 30L
        const val SHA256_LENGTH = 64
        val RUNNER_TOOLS = listOf("dirname", "git", "sed", "head", "cut", "mktemp", "grep", "cat", "rm", "awk")
        val CHECKSUM_TOOLS = listOf("sha256sum", "shasum", "perl")
    }
}

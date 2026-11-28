package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.vendor.JarPin
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.TimeUnit

/**
 * The runner `code-slop.sh`, which finds Java and the jar that mise.toml pins in the data directory of mise, without
 * mise on the PATH. A script in place of `java` prints its arguments, so the test needs neither Java 25 nor the jar.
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

    private fun java(exitCode: Int) {
        val java = Files.createDirectories(data.resolve("installs/java/temurin-25/bin")).resolve("java")
        Files.writeString(java, "#!/bin/sh\necho \"java \$*\"\nexit $exitCode\n")
        Files.setPosixFilePermissions(java, PosixFilePermissions.fromString("rwxr-xr-x"))
    }

    private fun run(
        checksum: String,
        environment: Map<String, String> = emptyMap(),
        path: String = "/usr/bin:/bin"
    ): Pair<Int, String> {
        val repository = Repository(work.resolve("repo"))
        repository.write(
            "mise.toml",
            "[tools]\njava = 'temurin-25'\n\"http:code-slop-cli\" = { version = \"2026-11\", " +
                "url = \"https://example.org/{{ version }}/code-slop-cli-{{ version }}.jar\", " +
                "checksum = \"sha256:$checksum\" }\n"
        )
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

        assertThat(code).isZero()
        assertThat(output).startsWith("code-slop:").contains("mise uninstall http:code-slop-cli@2026-11")
    }

    @Test
    fun `a jar whose checksum no tool on the PATH computes gets a note instead of a run, and in CI exit code 1`() {
        java(exitCode = 2)
        val tools = Files.createDirectories(work.resolve("tools"))
        RUNNER_TOOLS.forEach { name ->
            listOf("/usr/bin", "/bin").map { Path.of(it, name) }.firstOrNull(Files::isExecutable)?.let {
                Files.createSymbolicLink(tools.resolve(name), it)
            }
        }

        val local = run(JarPin.sha256(jar), path = tools.toString())
        val ci = run(JarPin.sha256(jar), mapOf("CI" to "true"), path = tools.toString())

        assertThat(local.first).isZero()
        assertThat(local.second).startsWith("code-slop:").doesNotContain("-jar")
        assertThat(ci.first).isEqualTo(1)
    }

    @Test
    fun `a missing jar gets a note and exit code 0, and in CI exit code 1`() {
        java(exitCode = 0)

        assertThat(run("0".repeat(SHA256_LENGTH)).first).isZero()
        assertThat(run("0".repeat(SHA256_LENGTH), mapOf("CI" to "true")).first).isEqualTo(1)
    }

    private companion object {
        const val TIMEOUT = 30L
        const val SHA256_LENGTH = 64
        val RUNNER_TOOLS = listOf("dirname", "git", "sed", "head", "cut", "mktemp", "grep", "cat", "rm")
    }
}

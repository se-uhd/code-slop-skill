package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.vendor.JarPin
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.TimeUnit

/**
 * The runner `code-slop.sh`, which finds Java and the jar that the mise configuration pins in the mise data directory,
 * without mise on the PATH. A script in place of `java` prints its arguments, so the tests need neither Java nor a jar.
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
        Files.writeString(java, "#!/bin/sh\necho \"java of $home $*\"\nexit $exitCode\n")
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
        config: Pair<String, String> = "mise.toml" to pin(checksum),
        shell: String = "/bin/sh"
    ): Pair<Int, String> {
        val repository = Repository(work.resolve("repo"))
        repository.write(config.first, config.second)
        val copy = repository.root.resolve(".claude/hooks/code-slop.sh")
        Files.createDirectories(copy.parent)
        Files.copy(runner, copy, StandardCopyOption.REPLACE_EXISTING)
        val process =
            ProcessBuilder(shell, copy.toString(), "check-commit", "--range", "HEAD").redirectErrorStream(true)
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
    @CsvSource("true, true", "false, true", "true, false")
    fun `a folder of CODE_SLOP_JAR without a jar gets a note that asks only for a jar there, also in a checkout`(
        checkout: Boolean,
        exists: Boolean
    ) {
        java(exitCode = 0)
        val folder = work.resolve("repo/cli/build/libs")
        if (exists) Files.createDirectories(folder)
        if (checkout) Repository(work.resolve("repo")).write("plugins/code-slop/hooks/code-slop.sh", "#!/bin/sh\n")

        val (code, output) = run(JarPin.sha256(jar), mapOf("CODE_SLOP_JAR" to folder.toString()))

        assertThat(code).isEqualTo(1)
        assertThat(output)
            .startsWith("code-slop:")
            .contains(folder.toString(), "jar there")
            .doesNotContain("CODE_SLOP_JAR to", "gradle :cli:shadowJar", "-jar")
    }

    @Test
    fun `a file of CODE_SLOP_JAR that is not a jar gets a note that asks to point the variable to a jar`() {
        java(exitCode = 0)
        val file = work.resolve("missing.jar")

        val (code, output) = run(JarPin.sha256(jar), mapOf("CODE_SLOP_JAR" to file.toString()))

        assertThat(code).isEqualTo(1)
        assertThat(output)
            .startsWith("code-slop:")
            .contains(file.toString(), "CODE_SLOP_JAR to")
            .doesNotContain("jar there", "-jar")
    }

    @Test
    fun `runs a jar of a folder of CODE_SLOP_JAR through a link of its own and removes it and those of ended runs`() {
        java(exitCode = 0)
        val folder = Files.createDirectories(work.resolve("jars"))
        Files.writeString(folder.resolve("code-slop-cli-2026-12.jar"), "jar")
        Files.writeString(folder.resolve(".code-slop-run-2147483646.jar"), "jar of an ended run")
        val live = ".code-slop-run-${ProcessHandle.current().pid()}.jar"
        Files.writeString(folder.resolve(live), "jar of a live run")

        val (code, output) = run(JarPin.sha256(jar), mapOf("CODE_SLOP_JAR" to folder.toString()))

        assertThat(code).isEqualTo(0)
        assertThat(output).contains("-jar $folder/.code-slop-run-").doesNotContain("code-slop-cli-2026-12.jar")
        assertThat(Files.list(folder).use { files -> files.map { it.fileName.toString() }.toList() })
            .containsExactlyInAnyOrder("code-slop-cli-2026-12.jar", live)
    }

    @Test
    fun `runs the jar of a read-only folder of CODE_SLOP_JAR by its path, without trying to link it there`() {
        java(exitCode = 0)
        val folder = Files.createDirectories(work.resolve("jars"))
        val picked = Files.writeString(folder.resolve("code-slop-cli-2026-12.jar"), "jar")
        val calls = work.resolve("ln-calls")
        val ln = Files.createDirectories(work.resolve("logged")).resolve("ln")
        Files.writeString(ln, $$"#!/bin/sh\necho \"$*\" >> '$$calls'\nexec /bin/ln \"$@\"\n")
        Files.setPosixFilePermissions(ln, PosixFilePermissions.fromString("rwxr-xr-x"))
        Files.setPosixFilePermissions(folder, PosixFilePermissions.fromString("r-xr-xr-x"))
        val environment = mapOf("CODE_SLOP_JAR" to folder.toString())

        val (code, output) =
            try {
                run(JarPin.sha256(jar), environment, path = "${ln.parent}:/usr/bin:/bin")
            } finally {
                Files.setPosixFilePermissions(folder, PosixFilePermissions.fromString("rwxr-xr-x"))
            }

        assertThat(code).isZero()
        assertThat(output).contains("-jar $picked check-commit")
        assertThat(calls).doesNotExist()
    }

    @ParameterizedTest
    @CsvSource("TERM, 143", "INT, 130", "HUP, 129")
    fun `removes the link and the temporary file of a run that a signal ends, also in dash`(
        signal: String,
        status: Int
    ) {
        val home = java(exitCode = 0)
        Files.writeString(home.resolve("bin/java"), $$"#!/bin/sh\nkill -$$signal $PPID\nsleep 1\n")
        val folder = Files.createDirectories(work.resolve("jars"))
        Files.writeString(folder.resolve("code-slop-cli-2026-12.jar"), "jar")
        val temporary = Files.createDirectories(work.resolve("tmp"))
        val environment = mapOf("CODE_SLOP_JAR" to folder.toString(), "TMPDIR" to temporary.toString())

        val (code, _) = run(JarPin.sha256(jar), environment, shell = DASH)

        assertThat(code).isEqualTo(status)
        assertThat(Files.list(folder).use { files -> files.map { it.fileName.toString() }.toList() })
            .containsExactly("code-slop-cli-2026-12.jar")
        assertThat(Files.list(temporary).use { it.toList() }).isEmpty()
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

        // External: https://wiki.ubuntu.com/DashAsBinSh /bin/sh in CI is dash, which skips an EXIT trap on a signal
        val DASH = listOf("/bin/dash", "/usr/bin/dash", "/bin/sh").first { Files.isExecutable(Path.of(it)) }
        val RUNNER_TOOLS = listOf("dirname", "git", "sed", "head", "cut", "mktemp", "grep", "cat", "rm", "awk")
        val CHECKSUM_TOOLS = listOf("sha256sum", "shasum", "perl")
    }
}

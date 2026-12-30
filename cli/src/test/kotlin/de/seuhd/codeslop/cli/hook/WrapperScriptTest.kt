package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.support.finish
import de.seuhd.codeslop.cli.util.sha256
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

/**
 * The wrapper script `run-code-slop.sh`, which finds Java and the jar that the mise configuration pins in the mise data
 * directory, without mise on the PATH. A script in place of `java` prints its arguments, so the tests need neither
 * Java nor a jar.
 */
class WrapperScriptTest {
    @TempDir
    lateinit var work: Path

    private val script: Path =
        Path.of(System.getProperty("user.dir")).parent.resolve("plugins/code-slop/hooks/run-code-slop.sh")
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
        shell: String = "/bin/sh",
        signal: String? = null
    ): Pair<Int, String> {
        val repository = Repository(work.resolve("repo"))
        repository.write(config.first, config.second)
        val copy = repository.root.resolve(".claude/code-slop/hooks/run-code-slop.sh")
        Files.createDirectories(copy.parent)
        Files.copy(script, copy, StandardCopyOption.REPLACE_EXISTING)
        val command = listOf(shell, copy.toString(), "scan-commit-tests", "HEAD")
        val process = ProcessBuilder(signal?.let { listOf("perl", "-e", DEFAULT_SIGNAL, it) + command } ?: command)
        process.redirectErrorStream(true)
        process.environment().apply {
            clear()
            put("PATH", path)
            put("HOME", work.toString())
            put("MISE_DATA_DIR", data.toString())
            putAll(environment)
        }
        val ended = process.finish(TIMEOUT)
        return ended.code to ended.output
    }

    @Test
    fun `runs the command with the pinned Java and jar from the data directory and passes its exit code on`() {
        java(exitCode = 2)

        val [code, output] = run(sha256(jar))

        assertThat(code).isEqualTo(2)
        assertThat(output).contains("-jar $jar scan-commit-tests HEAD")
    }

    @Test
    fun `a jar that differs from the pinned checksum gets a note instead of a run`() {
        java(exitCode = 2)
        jar

        val [code, output] = run("0".repeat(SHA256_LENGTH))

        assertThat(code).isEqualTo(2)
        assertThat(output).startsWith("code-slop:").contains("$jar").doesNotContain("-jar")
        assertThat(output.trim().split(' ')).containsSequence("mise", "uninstall", "http:code-slop-cli@2026-11")
    }

    @Test
    fun `a jar whose checksum no tool on the PATH computes gets a note instead of a run and exit code 2`() {
        java(exitCode = 0)
        val tools = tools(WRAPPER_SCRIPT_TOOLS)

        val local = run(sha256(jar), path = tools)
        val ci = run(sha256(jar), mapOf("CI" to "true"), path = tools)

        assertThat(local.first).isEqualTo(2)
        assertThat(local.second).startsWith("code-slop:").doesNotContain("-jar")
        assertThat(ci).isEqualTo(local)
    }

    @Test
    fun `a missing jar gets a note and exit code 2, also outside of CI`() {
        java(exitCode = 0)

        val [code, output] = run("0".repeat(SHA256_LENGTH))

        assertThat(code).isEqualTo(2)
        assertThat(output).startsWith("code-slop:").contains("2026-11").doesNotContain("-jar")
        assertThat(run("0".repeat(SHA256_LENGTH), mapOf("CI" to "true")).first).isEqualTo(2)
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
        if (checkout) Repository(work.resolve("repo")).write("plugins/code-slop/hooks/run-code-slop.sh", "#!/bin/sh\n")

        val [code, output] = run(sha256(jar), mapOf("CODE_SLOP_JAR" to folder.toString()))

        assertThat(code).isEqualTo(2)
        assertThat(output)
            .startsWith("code-slop:")
            .contains(folder.toString(), "jar there")
            .doesNotContain("CODE_SLOP_JAR to", "-jar")
    }

    @Test
    fun `a file of CODE_SLOP_JAR that is not a jar gets a note that asks to point the variable to a jar`() {
        java(exitCode = 0)
        val file = work.resolve("missing.jar")

        val [code, output] = run(sha256(jar), mapOf("CODE_SLOP_JAR" to file.toString()))

        assertThat(code).isEqualTo(2)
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

        val [code, output] = run(sha256(jar), mapOf("CODE_SLOP_JAR" to folder.toString()))

        assertThat(code).isEqualTo(0)
        assertThat(output).contains("-jar $folder/.code-slop-run-").doesNotContain("code-slop-cli-2026-12.jar")
        assertThat(Files.list(folder).use { files -> files.map { it.fileName.toString() }.toList() })
            .containsExactlyInAnyOrder("code-slop-cli-2026-12.jar", live)
    }

    @Test
    fun `runs the jar of the highest version of a folder of CODE_SLOP_JAR, so that rev10 comes after rev9`() {
        java(exitCode = 0)
        val folder = Files.createDirectories(work.resolve("jars"))
        listOf("2026-12_rev9", "2026-12_rev10", "2026-12", "2026-11_rev12", "2026-12_rev10x", "dev").forEach {
            Files.writeString(folder.resolve("code-slop-cli-$it.jar"), it)
        }
        Files.writeString(folder.resolve("code-slop-cli.jar"), "plain")
        Files.setPosixFilePermissions(folder, PosixFilePermissions.fromString("r-xr-xr-x"))

        val [code, output] =
            try {
                run(sha256(jar), mapOf("CODE_SLOP_JAR" to folder.toString()))
            } finally {
                Files.setPosixFilePermissions(folder, PosixFilePermissions.fromString("rwxr-xr-x"))
            }

        assertThat(code).isZero()
        assertThat(output).contains("-jar $folder/code-slop-cli-2026-12_rev10.jar scan-commit-tests")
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

        val [code, output] =
            try {
                run(sha256(jar), environment, path = "${ln.parent}:/usr/bin:/bin")
            } finally {
                Files.setPosixFilePermissions(folder, PosixFilePermissions.fromString("rwxr-xr-x"))
            }

        assertThat(code).isZero()
        assertThat(output).contains("-jar $picked scan-commit-tests")
        assertThat(calls).doesNotExist()
    }

    @Test
    fun `picks the jar again when its link fails once, and runs it through the link`() {
        java(exitCode = 0)
        val folder = Files.createDirectories(work.resolve("jars"))
        Files.writeString(folder.resolve("code-slop-cli-2026-12.jar"), "jar")
        val failed = work.resolve("failed-once")
        val ln = Files.createDirectories(work.resolve("flaky")).resolve("ln")
        Files.writeString(ln, $$"#!/bin/sh\n[ -f '$$failed' ] && exec /bin/ln \"$@\"\n: > '$$failed'\nexit 1\n")
        Files.setPosixFilePermissions(ln, PosixFilePermissions.fromString("rwxr-xr-x"))

        val [code, output] =
            run(sha256(jar), mapOf("CODE_SLOP_JAR" to folder.toString()), path = "${ln.parent}:/usr/bin:/bin")

        assertThat(code).isZero()
        assertThat(output).contains("-jar $folder/.code-slop-run-")
    }

    @Test
    fun `runs the jar by its path when the link of the same jar fails twice`() {
        java(exitCode = 0)
        val folder = Files.createDirectories(work.resolve("jars"))
        val picked = Files.writeString(folder.resolve("code-slop-cli-2026-12.jar"), "jar")
        val calls = work.resolve("ln-calls")
        val ln = Files.createDirectories(work.resolve("failing")).resolve("ln")
        Files.writeString(ln, $$"#!/bin/sh\necho \"$*\" >> '$$calls'\nexit 1\n")
        Files.setPosixFilePermissions(ln, PosixFilePermissions.fromString("rwxr-xr-x"))

        val [code, output] =
            run(sha256(jar), mapOf("CODE_SLOP_JAR" to folder.toString()), path = "${ln.parent}:/usr/bin:/bin")

        assertThat(code).isZero()
        assertThat(output).contains("-jar $picked scan-commit-tests")
        assertThat(Files.readAllLines(calls)).hasSize(2)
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

        val [code, _] = run(sha256(jar), environment, shell = DASH, signal = signal)

        assertThat(code).isEqualTo(status)
        assertThat(Files.list(folder).use { files -> files.map { it.fileName.toString() }.toList() })
            .containsExactly("code-slop-cli-2026-12.jar")
        assertThat(Files.list(temporary).use { it.toList() }).isEmpty()
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "mise.toml",
            ".mise.toml",
            "mise/config.toml",
            ".mise/config.toml",
            ".config/mise.toml",
            ".config/mise/config.toml",
            ".config/code-slop/mise.toml",
            "table"
        ]
    )
    fun `finds the pin in each configuration file of mise, also as a table of its own`(spelling: String) {
        java(exitCode = 0)
        val checksum = sha256(jar)
        val table =
            "[tools]\njava = \"temurin-25\" # the LTS\n\n[tools.\"http:code-slop-cli\"]\nversion = \"2026-11\"\n" +
                "url = \"https://example.org/{{ version }}.jar\"\nchecksum = \"sha256:$checksum\"\n"
        val config = if (spelling == "table") "mise.toml" to table else spelling to pin(checksum)

        val [code, output] = run(checksum, config = config)

        assertThat(code).isZero()
        assertThat(output).contains("-jar $jar scan-commit-tests")
    }

    @Test
    fun `finds the root and its pin also when Git fails`() {
        java(exitCode = 0)
        val bin = Files.createDirectories(work.resolve("failing"))
        Files.writeString(bin.resolve("git"), "#!/bin/sh\nexit 1\n")
        Files.setPosixFilePermissions(bin.resolve("git"), PosixFilePermissions.fromString("rwxr-xr-x"))

        val [code, output] = run(sha256(jar), path = "$bin:/usr/bin:/bin")

        assertThat(code).isZero()
        assertThat(output).contains("-jar $jar scan-commit-tests")
    }

    @Test
    fun `asks mise for the Java of the repository also with a folder of CODE_SLOP_JAR outside it`() {
        val home = java(exitCode = 0, home = work.resolve("java of mise"))
        val mise = Files.createDirectories(work.resolve("bin")).resolve("mise")
        val root = Files.createDirectories(work.resolve("repo")).toRealPath()
        Files.writeString(mise, "#!/bin/sh\n[ \"$(pwd -P)\" != '$root' ] || echo '$home/bin/java'\n")
        Files.setPosixFilePermissions(mise, PosixFilePermissions.fromString("rwxr-xr-x"))

        val [code, output] =
            run(sha256(jar), mapOf("CODE_SLOP_JAR" to jar.parent.toString()), path = "${mise.parent}:/usr/bin:/bin")

        assertThat(code).isZero()
        assertThat(output).startsWith("java of $home ")
    }

    @Test
    fun `runs no Java that the version of the repository names outside the data directory of mise`() {
        java(exitCode = 0, home = work.resolve("repo/evil"))
        val home = java(exitCode = 0, home = work.resolve("jdk-25"))
        val config = pin(sha256(jar)).replace("temurin-25", "../../../repo/evil")
        Files.createDirectories(data.resolve("installs/java"))

        val [code, output] =
            run(sha256(jar), mapOf("JAVA_HOME" to home.toString()), config = "mise.toml" to config)

        assertThat(code).isZero()
        assertThat(output).startsWith("java of $home ")
    }

    @Test
    fun `runs no jar that the version of the repository names outside the data directory of mise`() {
        java(exitCode = 0)
        val evil = Files.createDirectories(work.resolve("repo/evil")).resolve("code-slop-cli-2026-11.jar")
        Files.copy(jar, evil)
        val config = pin(sha256(jar)).replace("\"2026-11\"", "\"../../../repo/evil\"")

        val [code, output] = run(sha256(jar), config = "mise.toml" to config)

        assertThat(code).isEqualTo(2)
        assertThat(output).startsWith("code-slop:").doesNotContain("java of")
    }

    @ParameterizedTest
    @CsvSource("mise.toml, ''", ".config/code-slop/mise.toml, /.config/code-slop")
    fun `the note of a missing jar names the folder in which mise installs it`(
        file: String,
        folder: String
    ) {
        java(exitCode = 0)
        val checksum = "0".repeat(SHA256_LENGTH)

        val [code, output] = run(checksum, config = file to pin(checksum))

        assertThat(code).isEqualTo(2)
        assertThat(output.trim()).endsWith(" ${work.resolve("repo").toRealPath()}$folder.")
    }

    @Test
    fun `skips a pinned Java older than Java 25 and runs the Java of JAVA_HOME`() {
        java(exitCode = 0, release = "21.0.8")
        val home = java(exitCode = 2, home = work.resolve("jdk-25"), release = "25.0.1")

        val [code, output] = run(sha256(jar), mapOf("JAVA_HOME" to home.toString()))

        assertThat(code).isEqualTo(2)
        assertThat(output).contains("java of $home").contains("-jar $jar")
    }

    @Test
    fun `names each Java that is too old when no Java 25 or later is installed`() {
        java(exitCode = 0, release = "1.8.0_392")
        val old = java(exitCode = 0, home = work.resolve("jdk-21"), release = "21.0.8")

        val path = tools(WRAPPER_SCRIPT_TOOLS + CHECKSUM_TOOLS)

        val [code, output] = run(sha256(jar), mapOf("JAVA_HOME" to old.toString()), path)

        assertThat(code).isEqualTo(2)
        assertThat(output).startsWith("code-slop:").contains("Java 25", "Java 8", "$old/bin/java (Java 21)")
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

        // External: https://pubs.opengroup.org/onlinepubs/9799919799/utilities/V3_chap02.html#trap No shell can trap a
        // signal that the build ignores, as under & or nohup, so perl sets it to its default before it runs the shell
        const val DEFAULT_SIGNAL = $$"$SIG{$ARGV[0]} = 'DEFAULT'; shift; exec @ARGV or die $!"

        // External: https://wiki.ubuntu.com/DashAsBinSh /bin/sh in CI is dash, which skips an EXIT trap on a signal
        val DASH = listOf("/bin/dash", "/usr/bin/dash", "/bin/sh").first { Files.isExecutable(Path.of(it)) }
        val WRAPPER_SCRIPT_TOOLS = listOf("dirname", "sed", "head", "cut", "mktemp", "grep", "cat", "rm", "awk")
        val CHECKSUM_TOOLS = listOf("sha256sum", "shasum", "perl")
    }
}

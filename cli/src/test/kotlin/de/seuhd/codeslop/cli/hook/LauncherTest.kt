package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.util.Git
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.TimeUnit

/** The POSIX launcher of the plugin, which filters the events before it starts the JVM. */
class LauncherTest {
    @TempDir
    lateinit var work: Path

    private val launcher: Path =
        Path
            .of(
                System.getProperty("user.dir")
            ).parent
            .resolve("plugins/code-slop/hooks/code-slop-hook.sh")

    /** Runs the launcher on [event] with the variables [environment], where a null value removes the variable. */
    private fun run(
        event: String,
        environment: Map<String, String?> = emptyMap()
    ): Pair<Int, String> {
        val repository = Repository(work.resolve("repo"))
        val copy = repository.root.resolve(".claude/hooks/code-slop-hook.sh")
        Files.createDirectories(copy.parent)
        Files.copy(launcher, copy)
        Files.copy(launcher.resolveSibling("code-slop.sh"), copy.resolveSibling("code-slop.sh"))
        val process = ProcessBuilder("sh", copy.toString()).redirectErrorStream(true)
        process.environment()["CODE_SLOP_JAR"] = work.resolve("missing.jar").toString()
        environment.forEach { (name, value) ->
            if (value == null) process.environment().remove(name) else process.environment()[name] = value
        }
        val started = process.start()
        started.outputStream.use { it.write(event.toByteArray()) }
        val output = started.inputStream.bufferedReader().readText()
        check(started.waitFor(TIMEOUT, TimeUnit.SECONDS))
        return started.exitValue() to output
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            """{"tool_name":"Bash","tool_input":{"command":"ls -la"}}""",
            """{"tool_name":"Edit","tool_input":{"file_path":"/x/image.png"}}""",
            """{"tool_name":"Edit","transcript_path":"/x/t.jsonl","tool_input":{"file_path":"/x/notes.txt"}}""",
            """{"tool_name":"Edit","tool_input":{"file_path":"/x/Cargo.toml"}}""",
            """{"tool_name":"Bash","tool_input":{"command":"ls"},"tool_response":{"stdout":"git commit"}}"""
        ]
    )
    fun `skips an event that no check needs without a word`(event: String) {
        assertThat(run(event)).isEqualTo(0 to "")
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            """{"tool_name":"Bash","tool_input":{"command":"git commit -m x"}}""",
            """{"tool_name":"Edit","tool_input":{"file_path":"/x/ATest.kt"}}""",
            """{"hook_event_name":"Stop","stop_hook_active":false}""",
            """{"hook_event_name":"UserPromptSubmit","prompt":"Fix the parser"}"""
        ]
    )
    fun `names the missing jar and exits with 0 for an event that a check needs`(event: String) {
        val (code, output) = run(event)

        assertThat(code).isEqualTo(0)
        assertThat(output).startsWith("code-slop:")
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            """{"tool_name":"edit","tool_input":{"path":"test/mail.test.mjs"}}""",
            """{"tool_name":"edit","tool_input":{"path":"@README.MD"}}""",
            """{"tool_name":"write","tool_input":{"path":"scripts/run.bash"}}""",
            """{"tool_name":"apply_patch","tool_input":{"command":"*** Begin Patch\n*** Add File: a.cjs\n+x\n"}}""",
            """{"tool_name":"Write","tool_input":{"file_path":"/x/.claude/code-slop/code-slop.toml"}}""",
            """{"tool_name":"apply_patch","tool_input":{"command":"*** Begin Patch\n*** Delete File: b.tsv\n"}}"""
        ]
    )
    fun `passes an edit of every file type that a check reads`(event: String) {
        assertThat(run(event).second).startsWith("code-slop:")
    }

    @Test
    fun `keeps LF in the shell scripts of this repository on a checkout that converts line endings`() {
        val scripts =
            listOf(
                "plugins/code-slop/hooks/code-slop-hook.sh",
                "plugins/code-slop/hooks/code-slop.sh",
                ".githooks/commit-msg",
                "scripts/check-models.sh"
            )
        val root = launcher.parent.parent.parent.parent

        val attributes = Git.run(root, "check-attr", "eol", "--", *scripts.toTypedArray()).orEmpty().lines()

        assertThat(attributes).hasSize(scripts.size).allMatch { it.endsWith(": eol: lf") }
    }

    @Test
    fun `lists the extensions of every language adapter`() {
        val listed = Regex("""extensions='([^']*)'""").find(launcher.toFile().readText())?.groupValues?.get(1)

        assertThat(listed?.split('|')).containsExactlyInAnyOrderElementsOf(
            Languages.all.flatMap { it.extensions } + "md" + "tsv"
        )
    }

    @Test
    fun `skips a large event in linear time`() {
        val text = "See https://github.com/se-uhd/code-slop-skill for the details.\\n".repeat(LARGE)
        val event = """{"tool_name":"Edit","tool_input":{"file_path":"a.txt"},"tool_response":{"file":"$text"}}"""
        val started = System.nanoTime()

        val result = run(event)

        assertThat(result).isEqualTo(0 to "")
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(TIMEOUT / 3))
    }

    /** A script [name] in the directory `fake-bin` that prints [output] to stderr and exits with [code]. */
    private fun fake(
        name: String,
        output: String,
        code: Int
    ): Path {
        val script = work.resolve("fake-bin/$name")
        Files.createDirectories(script.parent)
        Files.writeString(script, "#!/bin/sh\nprintf '%s\\n' '$output' >&2\nexit $code\n")
        script.toFile().setExecutable(true)
        return script
    }

    /** The variables of a run with the scripts of `fake-bin` and the system tools only, and an existing jar. */
    private fun fakeEnvironment(javaHome: Path?): Map<String, String?> =
        mapOf(
            "PATH" to "${work.resolve("fake-bin")}:/usr/bin:/bin",
            "JAVA_HOME" to javaHome?.toString(),
            "CODE_SLOP_JAR" to Files.writeString(work.resolve("code-slop-cli-x.jar"), "jar").toString()
        )

    @Test
    fun `turns a Java that is too old for the jar into a note`() {
        fake("java", "java.lang.UnsupportedClassVersionError: class file version 69.0", 1)

        val (code, output) = run(STOP, fakeEnvironment(javaHome = null))

        assertThat(code).isEqualTo(0)
        assertThat(output).startsWith("code-slop:").contains("Java 25")
    }

    @Test
    fun `runs the Java of mise before the one of JAVA_HOME`() {
        val good = fake("java-25", "the Java of mise", 0)
        Files.writeString(work.resolve("fake-bin/mise"), "#!/bin/sh\n[ \"$1 $2\" = \"which java\" ] && echo $good\n")
        work.resolve("fake-bin/mise").toFile().setExecutable(true)
        val old = fake("old/bin/java", "java.lang.UnsupportedClassVersionError: class file version 69.0", 1)

        val (code, output) = run(STOP, fakeEnvironment(javaHome = old.parent.parent))

        assertThat(code).isEqualTo(0)
        assertThat(output).contains("the Java of mise")
    }

    private companion object {
        const val TIMEOUT = 30L
        const val LARGE = 40_000
        const val STOP = """{"hook_event_name":"Stop","stop_hook_active":false}"""
    }
}

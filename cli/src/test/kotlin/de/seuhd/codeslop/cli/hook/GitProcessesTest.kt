package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.json.Json
import de.seuhd.codeslop.cli.review.Reviews
import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.support.isolatedGit
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.lang.management.ManagementFactory
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/**
 * The decision of the hook on a push in a JVM of its own. Its `git` on the PATH logs each call before it runs Git, so
 * that a test counts the Git processes of the decision. The JVM runs with the JaCoCo agent of the test JVM, as in
 * `MainTest`, and without the global and the system configuration of Git, unless a test names a global one.
 */
class GitProcessesTest {
    @TempDir
    lateinit var work: Path

    private val log by lazy { work.resolve("git.log") }

    private val path: String = System.getenv("PATH")

    // The git of the PATH runs with the PATH of the test, since a shim of mise on it would find the logging git again
    private val bin by lazy {
        val git = path.split(File.pathSeparator).map { Path.of(it, "git") }.first { Files.isExecutable(it) }
        val wrapper = work.resolve("bin/git")
        Files.createDirectories(wrapper.parent)
        Files.writeString(
            wrapper,
            "#!/bin/sh\nprintf '%s\\n' \"$*\" >> '$log'\nPATH='$path'\nexec '$git' \"$@\"\n"
        )
        wrapper.toFile().setExecutable(true)
        wrapper.parent
    }

    private val coverageAgent =
        ManagementFactory.getRuntimeMXBean().inputArguments.filter { it.startsWith("-javaagent:") && "jacoco" in it }

    private data class Decision(
        val permission: String?,
        val calls: List<String>
    )

    private fun decide(
        root: Path,
        command: String,
        global: String = "/dev/null"
    ): Decision {
        Files.deleteIfExists(log)
        val java = Path.of(System.getProperty("java.home"), "bin", "java").toString()
        val args = listOf("-cp", System.getProperty("java.class.path"), "de.seuhd.codeslop.cli.MainKt", "hook")
        val process = ProcessBuilder(listOf(java) + coverageAgent + args + listOf("--root", root.toString()))
        process.environment()["PATH"] = "$bin${File.pathSeparator}$path"
        process.environment()["GIT_CONFIG_GLOBAL"] = global
        process.environment()["GIT_CONFIG_NOSYSTEM"] = "1"
        val started = process.redirectError(ProcessBuilder.Redirect.DISCARD).start()
        val event = Events.text("claude", "pre-tool-use-bash", root, command = command)
        started.outputStream.use { it.write(event.toByteArray()) }
        val output = started.inputStream.bufferedReader().readText()
        check(started.waitFor(TIMEOUT, TimeUnit.SECONDS)) { "the JVM of the hook did not end" }
        val specific = output.takeIf { it.isNotBlank() }?.let { (Json.parse(it) as Map<*, *>)["hookSpecificOutput"] }
        val calls = if (Files.exists(log)) Files.readAllLines(log) else emptyList()
        return Decision((specific as? Map<*, *>)?.get("permissionDecision") as String?, calls)
    }

    private fun outside(remote: Path): Repository =
        Repository(work.resolve("outside")).apply {
            git("fetch", "-q", remote.toString(), "main")
            git("reset", "-q", "--hard", "FETCH_HEAD")
            write("src/app.sh", "echo outside\n")
            commit("feat: say outside\n\n- Say outside")
        }

    @Test
    fun `starts Git at most 9 times to decide on a push in the project, here one whose hook pre-push changed`() {
        val repository =
            Repository(work.resolve("repo")).apply {
                write("code-slop.toml", "[review]\nrequired = true\n")
                write(".githooks/pre-push", "#!/bin/sh\nexit 0\n").toFile().setExecutable(true)
                commit()
                git("config", "core.hooksPath", ".githooks")
                val remote = Files.createDirectories(work.resolve("remote.git"))
                Repository.bare(remote)
                git("remote", "add", "origin", remote.toString())
                git("push", "-q", "-u", "origin", "main")
                write(".githooks/pre-push", "#!/bin/sh\nexit 1\n")
            }

        val decision = decide(repository.root, "git push origin main")

        assertThat(decision.permission).isEqualTo("ask")
        assertThat(decision.calls).hasSizeLessThanOrEqualTo(IN_PROJECT)
    }

    @Test
    fun `starts Git at most 25 times to refuse a push from a clone outside the project`() {
        val reviews = Reviews(work)
        val remote = reviews.remote().also { reviews.repository.git("push", "-q", "origin", "main") }
        val clone = outside(remote)

        val decision = decide(reviews.root, "git -C ${clone.root} push $remote main")

        assertThat(decision.permission).isEqualTo("deny")
        assertThat(decision.calls).hasSizeLessThanOrEqualTo(OUTSIDE)
    }

    @Test
    fun `refuses a push from a clone outside to a remote of the global configuration that pushes to the project`() {
        val reviews = Reviews(work)
        val remote = reviews.remote().also { reviews.repository.git("push", "-q", "origin", "main") }
        val clone = outside(remote)
        val other = Files.createDirectories(work.resolve("other.git")).also { Repository.bare(it) }
        val global = work.resolve("global.gitconfig")
        Files.writeString(global, "[remote \"glob\"]\n\turl = $other\n\tpushurl = $remote\n")
        val push = listOf("push", "--porcelain", "--dry-run", "--no-verify", "glob", "HEAD:refs/heads/main")
        val dry = isolatedGit(clone.root, push).apply { environment()["GIT_CONFIG_GLOBAL"] = global.toString() }.start()
        val pushed =
            dry.inputStream
                .bufferedReader()
                .readText()
                .lines()
                .filter { it.startsWith("To ") }
        check(dry.waitFor(TIMEOUT, TimeUnit.SECONDS))

        val decision = decide(reviews.root, "git -C ${clone.root} push glob main", global.toString())

        assertThat(pushed).containsExactly("To $remote")
        assertThat(decision.permission).isEqualTo("deny")
    }

    private companion object {
        const val TIMEOUT = 60L
        const val IN_PROJECT = 9
        const val OUTSIDE = 25
    }
}

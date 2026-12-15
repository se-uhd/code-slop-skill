package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.json.Json
import de.seuhd.codeslop.cli.review.Reviews
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.util.concurrent.TimeUnit

/**
 * The check of pushes (ADR 016) in a repository with reftable refs, which keeps its reflogs in the tables below
 * `.git/reftable/` and has no files below `.git/logs/`. The repository requires review records, has pushed main to a
 * bare remote, and holds copies of the launcher and the runner in `.claude/hooks/`.
 */
class ReftableWatchTest {
    @TempDir
    lateinit var work: Path

    private val hooks: Path = Path.of(System.getProperty("user.dir")).parent.resolve("plugins/code-slop/hooks")

    private val reviews by lazy {
        Reviews(work).apply {
            remote()
            repository.git("push", "-q", "-u", "origin", "main")
            repository.git("refs", "migrate", "--ref-format=reftable")
            val dir = Files.createDirectories(root.resolve(".claude/hooks"))
            listOf("code-slop-hook.sh", "code-slop.sh").forEach { Files.copy(hooks.resolve(it), dir.resolve(it)) }
        }
    }

    private fun push() {
        reviews.repository.git("push", "-q", "--no-verify", "origin", "main")
    }

    // ADR-016 the launcher with a missing jar, whose runner prints a note when the launcher starts the JVM
    private fun launch(event: String): String {
        val process = ProcessBuilder("sh", reviews.root.resolve(".claude/hooks/code-slop-hook.sh").toString())
        process.environment()["CODE_SLOP_JAR"] = work.resolve("missing.jar").toString()
        val started = process.redirectErrorStream(true).start()
        started.outputStream.use { it.write(event.toByteArray()) }
        val output = started.inputStream.bufferedReader().readText()
        check(started.waitFor(TIMEOUT, TimeUnit.SECONDS)) { output }
        return output
    }

    // ADR-016 sets the time of the file at path, or of each file in the directory at path, to millis ago
    private fun age(
        path: String,
        millis: Long
    ) {
        val time = FileTime.fromMillis(System.currentTimeMillis() - millis)
        val file = reviews.root.resolve(path)
        val files = if (Files.isDirectory(file)) Files.list(file).use { it.toList() } else listOf(file)
        files.forEach { Files.setLastModifiedTime(it, time) }
    }

    @Test
    fun `names a push without a review record after a shell command`() {
        val dispatcher = Dispatcher(reviews.root)
        dispatcher.handle(Events.parse("claude", "user-prompt-submit", reviews.root))
        val head = reviews.commit("src/app.sh", "echo unreviewed\n")
        push()

        val after = dispatcher.handle(Events.parse("claude", "post-tool-use-bash", reviews.root, command = "ls"))

        assertThat(Files.exists(reviews.root.resolve(".git/logs/refs/remotes"))).isFalse()
        assertThat((Json.parse(after.stdout) as Map<*, *>)["systemMessage"].toString())
            .contains("refs/remotes/origin/main", head.take(SHORT))
    }

    @Test
    fun `names the first push of a new branch, whose reflog starts with the push`() {
        val dispatcher = Dispatcher(reviews.root)
        dispatcher.handle(Events.parse("claude", "user-prompt-submit", reviews.root))
        reviews.repository.git("checkout", "-q", "-b", "feat")
        val head = reviews.commit("src/app.sh", "echo branch\n")
        reviews.repository.git("push", "-q", "--no-verify", "origin", "feat")

        val after = dispatcher.handle(Events.parse("claude", "post-tool-use-bash", reviews.root, command = "ls"))

        assertThat((Json.parse(after.stdout) as Map<*, *>)["systemMessage"].toString())
            .contains("refs/remotes/origin/feat", head.take(SHORT))
    }

    @Test
    fun `starts the JVM from the launcher once a push changed a table, also in a turn that the guard does not cover`() {
        val event = Events.text("claude", "post-tool-use-bash", reviews.root, command = "ls")
        PushWatch(reviews.root, Config.committed(reviews.root)) { true }.start()
        age(".git/code-slop/guard", AN_HOUR)
        age(".git/reftable", 2 * AN_HOUR)

        val same = launch(event)
        reviews.commit("src/app.sh", "echo unreviewed\n")
        push()
        age(".git/reftable", AN_HOUR / 2)
        val pushed = launch(event)
        reviews.repository.write(".git/code-slop/session-${Session.name("s-claude")}.unguarded", "")
        val unguarded = launch(event)

        assertThat(same).isEmpty()
        assertThat(listOf(pushed, unguarded)).allSatisfy { assertThat(it).startsWith("code-slop:") }
    }

    private companion object {
        const val TIMEOUT = 30L
        const val AN_HOUR = 3_600_000L
        const val SHORT = 12
    }
}

package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.support.Repository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/**
 * The work of the guard for one shell line (ADR 016). It reads the configuration once for the line, and it asks about
 * the line when its checks end after the deadline of the line.
 */
class ShellGuardLimitsTest {
    @TempDir
    lateinit var work: Path

    private val repository by lazy {
        Repository(work.resolve("repo")).apply {
            write("code-slop.toml", "[review]\nrequired = true\n")
            commit()
        }
    }

    @Test
    fun `reads the configuration of the worktree once for a push, which the checks and the push guard both read`() {
        val root = repository.root
        var reads = 0
        val counted = { tree: Path ->
            reads++
            Config.committed(tree)
        }
        val guard = ShellGuard(Worktrees(root), root, counted)

        guard.decide(Events.parse("claude", BASH, root, command = "git push origin main"))

        assertThat(reads).isEqualTo(1)
    }

    // ADR-016 the decision of a guard whose reads of the configuration take longer than the deadline of the line
    private fun late(command: String): TextGuard.Decision? {
        val root = repository.root
        var now = 0L
        val slow = { tree: Path ->
            now += TimeUnit.SECONDS.toNanos(LATE_SECONDS)
            Config.committed(tree)
        }
        val guard = ShellGuard(Worktrees(root), root, slow, clock = { now })
        return guard.decide(Events.parse("claude", BASH, root, command = command))
    }

    @Test
    fun `asks about a line whose checks end after the deadline of the line`() {
        assertThat(late("ls")).isInstanceOf(TextGuard.Decision.Ask::class.java)
    }

    private companion object {
        const val BASH = "pre-tool-use-bash"
        const val LATE_SECONDS = 30L
    }
}

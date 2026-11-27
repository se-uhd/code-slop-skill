package de.seuhd.codeslop.cli.hook

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class StopGuardTest {
    @TempDir
    lateinit var work: Path

    private val guard by lazy { StopGuard(work.resolve("state"), maxBlocks = 3) }

    @Test
    fun `lets a turn without findings end`() {
        assertThat(guard.decide(emptyList(), stopHookActive = false)).isEqualTo(StopGuard.Decision.Allow(null))
    }

    @Test
    fun `blocks the first attempt to end a turn with findings`() {
        assertThat(guard.decide(listOf("a"), stopHookActive = false)).isInstanceOf(StopGuard.Decision.Block::class.java)
    }

    @Test
    fun `blocks again while the findings change`() {
        guard.decide(listOf("a", "b"), stopHookActive = false)

        assertThat(guard.decide(listOf("a"), stopHookActive = true)).isInstanceOf(StopGuard.Decision.Block::class.java)
    }

    @Test
    fun `lets the turn end when the findings did not change since the last block`() {
        guard.decide(listOf("a"), stopHookActive = false)

        val decision = guard.decide(listOf("a"), stopHookActive = true)

        assertThat(decision).isInstanceOf(StopGuard.Decision.Allow::class.java)
        assertThat((decision as StopGuard.Decision.Allow).message).contains("a")
    }

    @Test
    fun `lets the turn end after the maximum number of blocks in a row`() {
        val decisions = (1..4).map { guard.decide(listOf("finding $it"), stopHookActive = it > 1) }

        assertThat(decisions.take(3)).allMatch { it is StopGuard.Decision.Block }
        assertThat(decisions.last()).isInstanceOf(StopGuard.Decision.Allow::class.java)
    }

    @Test
    fun `counts again in a new turn`() {
        (1..3).forEach { guard.decide(listOf("finding $it"), stopHookActive = it > 1) }

        assertThat(guard.decide(listOf("x"), stopHookActive = false)).isInstanceOf(StopGuard.Decision.Block::class.java)
    }

    @Test
    fun `uses the limit of the model that TLC checks`() {
        val config =
            Path
                .of(System.getProperty("user.dir"))
                .resolve("src/test/tla/StopHook.cfg")
                .toFile()
                .readText()

        assertThat(config).contains("MaxBlocks = ${StopGuard.DEFAULT_MAX_BLOCKS}")
    }

    @Test
    fun `names the state file after the session without unsafe characters`() {
        assertThat(StopGuard.stateFile(work, "a/b c")).isEqualTo(work.resolve("code-slop/stop-a_b_c"))
        assertThat(StopGuard.stateFile(work, null)).isEqualTo(work.resolve("code-slop/stop-default"))
    }
}

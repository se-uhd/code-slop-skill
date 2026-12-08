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
    fun `blocks the first attempt to end a turn with findings and gives them to the agent`() {
        val decision =
            guard.decide(
                listOf("a.kt:3: [fixed-sleep]", "b.kt:7: [always-passing-test]"),
                stopHookActive = false
            )

        assertThat(decision).isInstanceOf(StopGuard.Decision.Block::class.java)
        assertThat(
            (decision as StopGuard.Decision.Block).reason
        ).contains("a.kt:3: [fixed-sleep]", "b.kt:7: [always-passing-test]")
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
    fun `blocks at most the limit between two prompts, also when the run goes on after the end of the turn`() {
        val decisions = (1..6).map { guard.decide(listOf("finding $it"), stopHookActive = it > 1) }

        assertThat(decisions.count { it is StopGuard.Decision.Block }).isEqualTo(3)
    }

    @Test
    fun `never blocks with a limit of 0 or less`() {
        val decisions =
            listOf(0, -1).map { StopGuard(work.resolve("state-$it"), it).decide(listOf("a"), stopHookActive = false) }

        assertThat(decisions).allMatch { it is StopGuard.Decision.Allow && it.message != null }
    }

    @Test
    fun `counts again in a new turn`() {
        (1..3).forEach { guard.decide(listOf("finding $it"), stopHookActive = it > 1) }

        assertThat(guard.decide(listOf("x"), stopHookActive = false)).isInstanceOf(StopGuard.Decision.Block::class.java)
    }

    @Test
    fun `uses the limits of the models that TLC checks`() {
        val limits =
            Path
                .of(System.getProperty("user.dir"))
                .resolve("src/test/tla")
                .toFile()
                .listFiles { file -> file.name.startsWith("StopHook") && file.name.endsWith(".cfg") }
                .orEmpty()
                .mapNotNull {
                    Regex("""MaxBlocks = (\d+)""")
                        .find(it.readText())
                        ?.groupValues
                        ?.get(1)
                        ?.toInt()
                }

        // code-slop: allow boundary-from-production-constant the models of TLC have to cover the default limit of the
        // production code
        assertThat(limits).contains(0, 1, StopGuard.DEFAULT_MAX_BLOCKS)
    }

    @Test
    fun `asks about each passage once, quotes only the new ones, and keeps them until a prompt`() {
        val question = StopGuard.Question(block = "B1", ask = "Q1", ended = "E1")
        val asking = StopGuard(work.resolve("question"), maxBlocks = 3, question = question)

        val first = asking.decide(listOf("\"a\"", "\"b\"", "\"a\""), stopHookActive = false)
        val answer = asking.decide(listOf("\"a\""), stopHookActive = true)
        val next = asking.decide(listOf("\"b\"", "\"c\""), stopHookActive = true)
        val prompt = asking.decide(listOf("\"a\""), stopHookActive = false)

        assertThat((first as StopGuard.Decision.Block).reason).isEqualTo("code-slop: B1 (2):\n- \"a\"\n- \"b\"\nQ1")
        assertThat(answer).isEqualTo(StopGuard.Decision.Allow(null))
        assertThat((next as StopGuard.Decision.Block).reason).isEqualTo("code-slop: B1 (1):\n- \"c\"\nQ1")
        assertThat(prompt).isInstanceOf(StopGuard.Decision.Block::class.java)
    }

    @Test
    fun `skips the passages that an answer names as skipped, and not those before its first block`() {
        val question = StopGuard.Question(block = "B1", ask = "Q1", ended = "E1")
        val asking = StopGuard(work.resolve("question"), maxBlocks = 3, question = question)

        val first = asking.decide(listOf("r"), stopHookActive = false, skipped = listOf("r"))
        val answer = asking.decide(listOf("s", "a"), stopHookActive = true, skipped = listOf("s"))
        val reason = asking.decide(listOf("t"), stopHookActive = true, skipped = listOf("t"))

        assertThat(first).isInstanceOf(StopGuard.Decision.Block::class.java)
        assertThat((answer as StopGuard.Decision.Block).reason).isEqualTo("code-slop: B1 (1):\n- a\nQ1")
        assertThat(reason).isEqualTo(StopGuard.Decision.Allow(null))
    }

    @Test
    fun `ends the turn at the limit with the passages that it did not ask about`() {
        val question = StopGuard.Question(block = "B1", ask = "Q1", ended = "E1")
        val asking = StopGuard(work.resolve("question"), maxBlocks = 1, question = question)

        asking.decide(listOf("a"), stopHookActive = false)
        val limit = asking.decide(listOf("a", "b"), stopHookActive = true)

        assertThat(limit).isEqualTo(StopGuard.Decision.Allow("code-slop: E1 (1):\n- b"))
        assertThat(StopGuard(work.resolve("none"), maxBlocks = 0, question = question).decide(listOf("a"), false))
            .isEqualTo(StopGuard.Decision.Allow("code-slop: E1 (1):\n- a"))
    }

    @Test
    fun `names the state file after the session without unsafe characters`() {
        assertThat(StopGuard.stateFile(work, "a/b c")).isEqualTo(work.resolve("code-slop/stop-a_b_c"))
        assertThat(StopGuard.stateFile(work, null)).isEqualTo(work.resolve("code-slop/stop-default"))
    }
}

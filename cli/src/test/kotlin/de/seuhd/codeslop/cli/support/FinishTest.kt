package de.seuhd.codeslop.cli.support

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/** The helper that runs a process of a test to its end or to its time limit. */
@Timeout(value = HANG_SECONDS, unit = TimeUnit.SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class FinishTest {
    @TempDir
    lateinit var work: Path

    @Test
    fun `fails at the time limit and kills a process that does not end, together with its child`() {
        val pids = work.resolve("pids")
        val shell = ProcessBuilder("sh", "-c", $$"echo $$ > \"$PIDS\"; sleep 600 & echo $! >> \"$PIDS\"; wait")
        shell.environment()["PIDS"] = pids.toString()
        val started = { if (Files.exists(pids)) Files.readAllLines(pids) else emptyList() }

        val running = shell.begin()
        val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT)
        while (started().size < 2 && System.nanoTime() < end) Thread.onSpinWait()
        assertThatThrownBy { running.finish(1) }.isInstanceOf(IllegalStateException::class.java)

        val alive =
            started().map { pid ->
                ProcessHandle.of(pid.toLong()).map { it.onExit().get(TIMEOUT, TimeUnit.SECONDS).isAlive }.orElse(false)
            }
        assertThat(alive).containsExactly(false, false)
    }

    @Test
    fun `gives a process its input and then the end of it, and returns the exit code and the two outputs`() {
        val ended = ProcessBuilder("sh", "-c", "cat; echo error >&2; exit 3").finish(TIMEOUT, "input\n")

        assertThat(listOf(ended.code, ended.output, ended.error)).containsExactly(3, "input\n", "error\n")
    }

    @Test
    fun `runs the processes that begin started at once`() {
        val mark = work.resolve("mark")
        val waiting = ProcessBuilder("sh", "-c", $$"while [ ! -f \"$MARK\" ]; do sleep 0.1; done; echo seen")
        val marking = ProcessBuilder("touch", mark.toString())
        waiting.environment()["MARK"] = mark.toString()

        val started = listOf(waiting, marking).map { it.begin() }
        val ended = started.map { it.finish(TIMEOUT) }

        assertThat(ended.map { it.code to it.output }).containsExactly(0 to "seen\n", 0 to "")
    }

    @Test
    fun `close ends a process that begin started and that still runs`() {
        val running = ProcessBuilder("sleep", "600").begin()

        running.close()

        val ended = running.handle.onExit().get(TIMEOUT, TimeUnit.SECONDS)
        assertThat(ended.isAlive).isFalse()
    }

    private companion object {
        const val TIMEOUT = 60L
    }
}

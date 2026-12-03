package de.seuhd.codeslop.cli.tests.detectors.common

import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.detectors.Detection
import de.seuhd.codeslop.cli.tests.detectors.go.GoClock
import de.seuhd.codeslop.cli.tests.detectors.kotlin.JvmClock
import de.seuhd.codeslop.cli.tests.detectors.shell.BatsClock
import de.seuhd.codeslop.cli.tests.detectors.typescript.NodeClock
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource
import java.nio.file.Path

/** A read of the clock whose value only limits a polling loop is no candidate of `uncontrolled-clock-or-locale`. */
class ClockReadsTest {
    @TempDir
    lateinit var root: Path

    @ParameterizedTest(name = "{1}: {3}")
    @MethodSource("typescript", "deadlines", "go", "kotlin", "shell")
    fun `reports the reads of the clock that do more than limit a polling loop`(
        detector: Detector,
        path: String,
        text: String,
        lines: List<Int>
    ) {
        assertThat(Detection(root).lines(detector, path, text.trimIndent())).containsExactlyElementsOf(lines)
    }

    companion object {
        @JvmStatic
        fun typescript(): List<Arguments> =
            listOf(
                Arguments.of(
                    NodeClock(),
                    "connection.test.ts",
                    $$"""
                    async function until(what: string, cond: () => boolean, ms = 5_000): Promise<void> {
                      const end = Date.now() + ms;
                      while (!cond()) {
                        if (Date.now() > end) throw new Error(`timed out waiting for ${what}`);
                        await new Promise((r) => setTimeout(r, 10));
                      }
                    }
                    const clock: Clock = { ts: () => Date.now() };
                    """,
                    listOf(8)
                ),
                Arguments.of(
                    NodeClock(),
                    "loops.test.ts",
                    """
                    while (!ready()) {
                      stamps.push(Date.now());
                    }
                    for (const x of xs) {
                      if (new Date() > x) late++;
                    }
                    while (!ready()) if (late) last = Date.now();
                    for (let end = Date.now() + 1000; Date.now() < end; ) await tick();
                    """,
                    listOf(2, 5, 7)
                ),
                Arguments.of(
                    NodeClock(),
                    "unclosed.test.ts",
                    """
                    test("waits", async () => {
                      const end = Date.now() + 1000;
                      while (!ready()) {
                        if (Date.now() > end) break;
                      }
                    """,
                    emptyList<Int>()
                )
            )

        @JvmStatic
        fun deadlines(): List<Arguments> =
            listOf(
                Arguments.of(
                    NodeClock(),
                    "deadline.test.ts",
                    """
                    const end = Date.now() + 1000;
                    while (!ready()) {
                      if (Date.now() > end) break;
                    }
                    expect(end).toBeGreaterThan(0);
                    """,
                    listOf(1)
                ),
                Arguments.of(
                    NodeClock(),
                    "reassigned.test.ts",
                    """
                    let end = Date.now() + 1000;
                    while (!ready()) {
                      if (Date.now() > end) break;
                    }
                    end = 0;
                    expect(end).toBe(0);
                    """,
                    emptyList<Int>()
                ),
                Arguments.of(
                    NodeClock(),
                    "scoped.test.ts",
                    """
                    function until(cond: () => boolean) {
                      const end = Date.now() + 1000;
                      while (!cond()) {
                        if (Date.now() > end) break;
                      }
                    }
                    test("ends", () => expect(end).toBe(1));
                    """,
                    emptyList<Int>()
                ),
                Arguments.of(
                    NodeClock(),
                    "property.test.ts",
                    """
                    const limits = { end: Date.now() + 1000 };
                    while (!ready()) {
                      if (Date.now() > end) break;
                    }
                    """,
                    listOf(1)
                )
            )

        @JvmStatic
        fun go(): List<Arguments> =
            listOf(
                Arguments.of(
                    GoClock(),
                    "cart_test.go",
                    """
                    func TestPolls(t *testing.T) {
                    	deadline := time.Now().Add(time.Second)
                    	for time.Now().Before(deadline) {
                    		if ready() {
                    			return
                    		}
                    		time.Sleep(time.Millisecond)
                    	}
                    	for start := time.Now(); ; time.Sleep(time.Millisecond) {
                    		if ready() || time.Since(start) > time.Second {
                    			break
                    		}
                    	}
                    	order := Order{CreatedAt: time.Now()}
                    }
                    """,
                    listOf(14)
                )
            )

        @JvmStatic
        fun kotlin(): List<Arguments> =
            listOf(
                Arguments.of(
                    JvmClock(),
                    "src/test/kotlin/CartTest.kt",
                    """
                    @Test
                    fun polls() {
                        val deadline = System.currentTimeMillis() + 5_000
                        while (!ready()) {
                            if (System.currentTimeMillis() > deadline) fail("timeout")
                            Thread.sleep(10)
                        }
                        val end: Instant = Instant.now().plusSeconds(5)
                        while (Instant.now().isBefore(end)) {
                            if (ready()) break
                        }
                        val order = Order(createdAt = Instant.now())
                        order.paidAt = Instant.now()
                    }
                    """,
                    listOf(12, 13)
                )
            )

        @JvmStatic
        fun shell(): List<Arguments> =
            listOf(
                Arguments.of(
                    BatsClock(),
                    "lock.bats",
                    $$"""
                    @test "waits for the lock" {
                        local end=$(( $(date +%s) + 10 ))
                        while [ "$(date +%s)" -lt "$end" ]; do
                            [ -f ready ] && break
                            sleep 1
                        done
                        now=$(date +%s)
                        until (( $(date +%s) > limit )); do sleep 1; done
                        published=$(date -d 2026-03-24T19:52:03Z +%s)
                        cutoff=$(date -d 2026-03-01 +%s)
                        renewal="$(date -u -d "@$expiry" '+%Y-%m-%d %H:%M UTC')"
                    }
                    """,
                    listOf(7, 10)
                )
            )
    }
}

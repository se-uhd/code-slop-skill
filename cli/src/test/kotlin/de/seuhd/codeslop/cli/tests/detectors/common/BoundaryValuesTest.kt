package de.seuhd.codeslop.cli.tests.detectors.common

import de.seuhd.codeslop.cli.tests.detectors.RepositoryScan
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/**
 * `boundary-from-production-constant` reads a constant as a boundary value in TypeScript and Kotlin, as it does in
 * Bats. An action counts only when a check follows it, which is not the case for the `BATCH_MS` ticks of pi-mattermost.
 * A builder of an expected text fills in the text, as `say timed_out` of seuhd-infra does.
 */
class BoundaryValuesTest {
    @TempDir
    lateinit var root: Path

    @Test
    fun `reads the constants of a test of TypeScript as boundary values`() {
        val production =
            "export const BATCH_MS = 300\nexport const SHOW_DELAY_MS = 200\nexport const SEND_MS = 60_000\n"
        val text =
            """
            import test from 'node:test'
            import assert from 'node:assert/strict'
            import { BATCH_MS, SHOW_DELAY_MS, SEND_MS, Runtime } from '../src/runtime.ts'

            test('masks a secret across the batches', () => {
              const runtime = new Runtime()
              try {
                runtime.update('key sk-abc')
                mock.timers.tick(BATCH_MS)
                runtime.update('key sk-abcdefghij')
                mock.timers.tick(BATCH_MS)
                runtime.end()
              } finally {
                mock.timers.reset()
              }
              assert.equal(runtime.text(), 'key [redacted]')
            })

            test('shows the bar after the delay', async () => {
              const runtime = new Runtime()
              await advance(SHOW_DELAY_MS)
              assert.equal(runtime.visible(), true)
              assert.equal(runtime.timeout(), SEND_MS)
              assert.equal(runtime.error(), message('timed out', SEND_MS))
              assert.equal(limitOf(SEND_MS), 3)
              expect(runtime.error()).toBe(message(SEND_MS))
              expect(runtime.wait(SEND_MS)).toBe(true)
              const input = 'x'.repeat(SEND_MS)
              assert.ok(runtime.accepts(input))
              assert.ok(runtime.accepts(SEND_MS))
              runtime.wait(SEND_MS).then(done)
              advance(SHOW_DELAY_MS - 1)
              advance(1 + SHOW_DELAY_MS)
              await advance(SHOW_DELAY_MS)
              runtime.wait(SEND_MS).then(done)
            })
            """.trimIndent()

        val lines =
            RepositoryScan(root).errors(RULE, "test/runtime.test.ts", text, mapOf("src/runtime.ts" to production))

        assertThat(lines).containsExactly(21, 23, 25, 27, 28, 30, 31, 32, 33, 35)
    }

    @Test
    fun `reads the constants of a test of Kotlin as boundary values, with the expected value first`() {
        val production =
            "package shop\n\nobject Limits {\n    const val MAX_TITLE = 80\n    const val TIMEOUT_SECONDS = 30\n}\n"
        val text =
            """
            package shop

            import org.junit.jupiter.api.Test

            class LimitsTest {
                @Test
                fun expires() {
                    clock.advance(Limits.TIMEOUT_SECONDS)
                    clock.advance(Limits.TIMEOUT_SECONDS)
                    assertEquals(true, expired())
                    assertEquals(tooLong(Limits.MAX_TITLE), message())
                    assertEquals("x", title(Limits.MAX_TITLE))
                    assertThat(message()).isEqualTo(tooLong(Limits.MAX_TITLE))
                    assertThat(Limits.MAX_TITLE).isEqualTo(80)
                    assertTrue(accepts(Limits.MAX_TITLE))
                }
            }
            """.trimIndent()

        val lines =
            RepositoryScan(root).errors(
                RULE,
                "src/test/kotlin/shop/LimitsTest.kt",
                text,
                mapOf("src/main/kotlin/shop/Limits.kt" to production)
            )

        assertThat(lines).containsExactly(9, 12, 14, 15)
    }

    private companion object {
        const val RULE = "boundary-from-production-constant"
    }
}

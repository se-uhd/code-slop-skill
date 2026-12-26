package de.seuhd.codeslop.cli.tests.detectors.typescript

import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.detectors.Detection
import de.seuhd.codeslop.cli.tests.detectors.RepositoryScan
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class TypeScriptDetectorsTest {
    @TempDir
    lateinit var root: Path

    private fun lines(
        detector: Detector,
        text: String,
        path: String = "cart.test.ts"
    ) = Detection(root).lines(detector, path, text)

    @Test
    fun `finds a skipIf that always skips and a runIf that never runs`() {
        val text =
            """
            test.skipIf(true)('a', () => {})
            test.skipIf(false)('b', () => {})
            test.runIf(false)('c', () => {})
            test.runIf(true)('d', () => {})
            test.skipIf(process.env.CI)('e', () => {})
            """.trimIndent()

        assertThat(lines(VitestSkippedTest(), text)).containsExactly(1, 3)
    }

    @Test
    fun `finds a literal checked against a literal and a soft assertion of a value with itself`() {
        val text =
            """
            expect(1).toBeLessThan(2)
            expect(200).toBe(response.status)
            expect(total).not.toBe(total)
            expect.soft(total).toBe(total)
            expect(total).toBe(300)
            """.trimIndent()

        assertThat(lines(VitestTrivialExpect(), text)).containsExactly(1, 4)
    }

    @Test
    fun `finds an assertion of node test that passes for any error`() {
        val text =
            """
            assert.throws(() => parse(''))
            assert.throws(() => parse(''), TypeError)
            assert.throws(() => parse(''), 'must fail')
            await assert.rejects(load(), { name: 'TypeError', message: /x/ })
            assert.throws(() => parse(""), "must fail")
            assert.throws(() => parse(``), `must fail`)
            assert.throws(() => check(a, [b, c]), /bad/)
            assert.throws(() => parse(''),)
            assert.throws(
            """.trimIndent()

        assertThat(lines(NodeTestAnyError(), text)).containsExactly(1, 3, 5, 6, 8)
    }

    @Test
    fun `finds an assertion of node test that cannot fail`() {
        val text =
            """
            assert(true)
            assert.ok(result)
            assert.equal(cart.total, cart.total)
            assert.deepStrictEqual(total(), total())
            assert.strictEqual(cart.total, 300)
            """.trimIndent()

        assertThat(lines(NodeTestTrivialAssertion(), text)).containsExactly(1, 3)
    }

    @Test
    fun `finds a fixed wait, also in a loop that counts`() {
        val text =
            """
            it("waits", (done) => {
              setTimeout(done, 100)
              for (const item of items) {
                setTimeout(() => done(), 100)
              }
              setTimeout(done, 0)
              setTimeout(done)
            })
            """.trimIndent()

        assertThat(lines(NodeSleep(), text)).containsExactly(2, 4)
    }

    @Test
    fun `finds a timer that resolves the wait of the test, and reports a timer that acts as a warning`() {
        val text =
            """
            await new Promise((resolve) => setTimeout(resolve, 100))
            await new Promise<void>((r) => { setTimeout(() => { r(); }, 100) })
            await new Promise((r) => globalThis.setTimeout(r, 100))
            setTimeout(() => session.update({ state: "done" }), 30)
            setTimeout(() => controller.abort(), 100)
            setTimeout(tick, 100)
            await new Promise((resolve, reject) => setTimeout(reject, 100))
            const sleep = promisify(setTimeout)
            await sleep(100)
            await scheduler.wait(100)
            await sleep(0)
            await new Promise((resolve) => clock.setTimeout(resolve, 100))
            await new Promise((resolve) => setTimeout(() => { resolve(); done = true }, 100))
            const late = count > ((resolve) => setTimeout(resolve, 100))
            """.trimIndent()
        val imports = "import { promisify } from \"node:util\"\nimport { scheduler } from \"node:timers/promises\"\n"

        val scan = RepositoryScan(root)

        assertThat(scan.errors("fixed-wait", "cart.test.ts", imports + text).map { it - 2 })
            .containsExactly(1, 2, 3, 9, 10)
        assertThat(scan.candidates("fixed-wait", "cart.test.ts", imports + text).map { it - 2 })
            .containsExactly(4, 5, 6, 7, 13, 14)
    }

    @Test
    fun `takes a timer next to another promise of Promise race as a deadline, and a timer alone as a wait`() {
        val text =
            """
            await Promise.race([exited, new Promise((resolve) => setTimeout(resolve, 15000))])
            await Promise.race([exited, sleep(3000).then(() => false)])
            await Promise.race([exited, new Promise((_, reject) => setTimeout(() => reject(new Error("late")), 5000))])
            await Promise.race([new Promise((resolve) => setTimeout(resolve, 100))])
            await Promise.all([exited, new Promise((resolve) => setTimeout(resolve, 100))])
            await Promise.race(timers.map(() => sleep(100)))
            await Promise.race([exited, sleep(100)].slice(1))
            await sleep(100)
            """.trimIndent()
        val imports = "import { setTimeout as sleep } from \"node:timers/promises\"\n"

        assertThat(lines(NodeSleep(), imports + text).map { it - 1 }).containsExactly(4, 5, 6, 7, 8)
        assertThat(lines(NodeTimer(), imports + text)).isEmpty()
    }
}

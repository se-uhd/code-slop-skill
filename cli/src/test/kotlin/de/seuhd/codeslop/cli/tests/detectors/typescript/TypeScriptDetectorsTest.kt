package de.seuhd.codeslop.cli.tests.detectors.typescript

import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.detectors.Detection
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
    fun `finds expect without a matcher`() {
        val text =
            """
            expect(total)
            expect(total).toBe(300)
            expect(total)
              .toBe(300)
            chai.expect(total)
            expect(total
            """.trimIndent()

        assertThat(lines(VitestExpectWithoutMatcher(), text)).containsExactly(1)
    }

    @Test
    fun `finds an asynchronous assertion that nobody awaits`() {
        val text =
            """
            test('loads', async () => {
              expect(load()).resolves.toBe(1)
              await expect(load()).resolves.toBe(1)
              expect(load()).rejects.toThrow()
              return expect(load()).resolves.toBe(1)
            })
            test('waits', async () => {
              void expect(load()).resolves.toBe(1)
              await
                expect(load()).resolves.toBe(1)
              expect(total).toBe(1)
              const pending = () => expect(load()).resolves.toBe(1)
              expect.poll(() => count()).toBe(1)
              expect.soft(load()).resolves.toBe(1)
              expect(load(
            })
            """.trimIndent()

        assertThat(lines(VitestAsyncWithoutAwait(), text)).containsExactly(2, 4, 8, 13, 14)
    }

    @Test
    fun `finds an asynchronous matcher of Playwright that nobody awaits`() {
        val text =
            """
            test('shows the cart', async ({ page }) => {
              expect(page.locator('h1')).toBeVisible()
              await expect(page).toHaveTitle('Cart')
              expect(page).toHaveURL(/cart/)
              expect(count).toBe(1)
            })
            """.trimIndent()

        assertThat(lines(PlaywrightAsyncWithoutAwait(), text)).containsExactly(2, 4)
        assertThat(lines(VitestAsyncWithoutAwait(), text)).isEmpty()
    }

    @Test
    fun `finds an assertion in a callback of forEach, in each form of a function`() {
        val text =
            """
            test('loads', async () => {
              items.forEach(item => expect(load(item)).resolves.toBe(1))
              items.forEach((item) => expect(load(item)).resolves.toBe(1))
              items.forEach(async function (item) {
                await expect(load(item)).resolves.toBe(1)
              })
              items.forEach(async function check(item) {
                await expect(load(item)).resolves.toBe(1)
              })
              for (const item of items) {
                await expect(load(item)).resolves.toBe(1)
              }
            })
            """.trimIndent()

        assertThat(lines(VitestAsyncWithoutAwait(), text)).containsExactly(2, 3, 5, 8)
    }

    @Test
    fun `finds the assertions in a Promise all that nobody awaits`() {
        val text =
            """
            test('loads', async () => {
              Promise.all([
                expect(load(1)).resolves.toBe(1),
                expect(load(2)).resolves.toBe(2),
              ])
              await Promise.all([
                expect(load(1)).resolves.toBe(1),
                expect(load(2)).resolves.toBe(2),
              ])
            })
            """.trimIndent()

        assertThat(lines(VitestAsyncWithoutAwait(), text)).containsExactly(3, 4)
    }

    @Test
    fun `follows a statement over line breaks, but not into the statement before`() {
        val text =
            """
            test('loads', () => {
              return ready
                ? expect(load()).resolves.toBe(1)
                : expect(load()).rejects.toThrow('closed')
            })
            test('saves', async () => {
              await save(load())
              expect(load()).resolves.toBe(1)
            })
            """.trimIndent()

        assertThat(lines(VitestAsyncWithoutAwait(), text)).containsExactly(8)
    }

    @Test
    fun `finds a test that fit or fdescribe focuses`() {
        val text =
            """
            fit('adds the prices', () => {})
            fdescribe('cart', () => {})
            it('rounds the total', () => {})
            """.trimIndent()

        assertThat(lines(JestFocusedTest(), text)).containsExactly(1, 2)
    }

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
    fun `finds retries above 0 in the configuration of Playwright`() {
        val text =
            """
            export default defineConfig({
              retries: 0,
              projects: [
                { name: 'chromium', retries: isCI() ? 2 : 0 },
                { name: 'firefox', retries: parseInt(process.env.RETRIES ?? '0', 10) },
              ],
            })
            """.trimIndent()

        assertThat(lines(PlaywrightRetry(), text, "playwright.config.ts")).containsExactly(4)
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
    fun `finds a focused test after an import on the same line`() {
        val text =
            """
            import { test } from "node:test"; test.only("first", () => {});
            import { only } from "./describe.js"; only.skip("x");
            """.trimIndent()

        assertThat(lines(NodeTestFocusedTest(), text)).containsExactly(1)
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
    fun `finds a timer that resolves the wait of the test, and reports a timer that acts as a candidate`() {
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
            """.trimIndent()
        val imports = "import { promisify } from \"node:util\"\nimport { scheduler } from \"node:timers/promises\"\n"

        assertThat(lines(NodeSleep(), imports + text).map { it - 2 }).containsExactly(1, 2, 3, 9, 10)
        assertThat(lines(NodeTimer(), imports + text).map { it - 2 }).containsExactly(4, 5, 6, 7, 13)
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

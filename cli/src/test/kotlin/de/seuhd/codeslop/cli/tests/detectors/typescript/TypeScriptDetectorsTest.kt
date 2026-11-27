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
        text: String
    ) = Detection(root).lines(detector, "cart.test.ts", text)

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
    fun `finds a fixed wait, also in a loop that counts`() {
        val text =
            """
            setTimeout(done, 100)
            for (const item of items) {
              setTimeout(done, 100)
            }
            setTimeout(done, 0)
            setTimeout(done)
            """.trimIndent()

        assertThat(lines(NodeSleep(), text)).containsExactly(1, 3)
    }
}

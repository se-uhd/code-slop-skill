package de.seuhd.codeslop.cli.tests.detectors.typescript

import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.detectors.Detection
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/** The forms of the second adversarial review that the TypeScript detectors find, each next to a form that passes. */
class TypeScriptFormsTest {
    @TempDir
    lateinit var root: Path

    private fun lines(
        detector: Detector,
        text: String,
        path: String = "cart.test.ts"
    ) = Detection(root).lines(detector, path, text)

    @Test
    fun `finds a focused and a skipped test through a namespace import and a member in brackets`() {
        val text =
            """
            import * as vt from "vitest";
            vt.it.only("a", () => {});
            test["only"]("b", () => {});
            vt.test.skip("c", () => {});
            test["skip"]("d", () => {});
            other.it.only("e", () => {});
            """.trimIndent()

        assertThat(lines(VitestFocusedTest(), text)).containsExactly(2, 3)
        assertThat(lines(VitestSkippedTest(), text)).containsExactly(4, 5)
    }

    @Test
    fun `finds a skip of the context of a test without a reason`() {
        val text =
            """
            test("a", (ctx) => { ctx.skip(); });
            test("b", (ctx) => { ctx.skip("Waits for issue 42"); });
            test("c", (ctx) => { ctx.skip(isCI); });
            test("d", (ctx) => { ctx.skip(""); });
            test("e", async ({ page }, info) => { info.skip(); });
            test("f", ({ skip }) => { skip(); });
            test("g", function (ctx) { ctx.skip(); });
            helper((ctx) => { ctx.skip(); });
            """.trimIndent()

        assertThat(lines(VitestSkippedTest(), text)).containsExactly(1, 4, 7)
        assertThat(lines(PlaywrightSkippedTest(), text, "e2e/cart.spec.ts")).containsExactly(5)
        assertThat(lines(NodeTestSkippedTest(), text)).containsExactly(1, 4, 7)
    }

    @Test
    fun `finds a skip and a todo of node test by a method or an option at their lines`() {
        val text =
            """
            import { test, it } from "node:test";
            test.skip("a", () => {});
            test("b", () => {});
            it.todo("c");
            test("d", { skip: true }, () => {});
            """.trimIndent()

        assertThat(lines(NodeTestSkippedTest(), text)).containsExactly(2, 4, 5)
    }

    @Test
    fun `reads the reason of a skip in a template as written`() {
        val text =
            "import { test } from \"@playwright/test\";\n" +
                "test.skip(!process.env.API, `Needs the server at \${url}`);\n" +
                "test.skip(!process.env.API, `\${reason}`);\n" +
                "test.skip(!process.env.API, ``);\n"

        assertThat(lines(PlaywrightSkippedTest(), text, "e2e/cart.spec.ts")).containsExactly(4)
    }

    @Test
    fun `finds an assertion in a map whose array nobody uses, an unawaited step, and an async function run at once`() {
        val text =
            """
            test("a", async ({ page }) => {
              items.map((l) => expect(l).toBeVisible());
              await Promise.all(items.map((l) => expect(l).toBeVisible()));
              const checks = items.map((l) => expect(l).toBeVisible());
              test.step("s", async () => { await expect(page).toHaveURL("/x"); });
              await test.step("t", async () => { await expect(page).toHaveURL("/x"); });
              (async () => { await expect(page).toHaveTitle("x"); })();
              await (async () => { await expect(page).toHaveTitle("x"); })();
              (async () => { await load(); })();
              return checks;
            });
            """.trimIndent()

        assertThat(lines(PlaywrightAsyncWithoutAwait(), text, "e2e/cart.spec.ts")).containsExactly(2, 5, 7)
        assertThat(lines(VitestAsyncWithoutAwait(), text)).containsExactly(7)
    }

    @Test
    fun `finds a rejection of any error and a regular expression that matches any message`() {
        val text =
            """
            await expect(load()).rejects.toBeInstanceOf(Error);
            await expect(load()).rejects.toBeInstanceOf(TypeError);
            expect(value).toBeInstanceOf(Error);
            expect(() => load()).toThrow(/.*/);
            expect(() => load()).toThrow(/^.*${'$'}/);
            expect(() => load()).toThrow(/not found/);
            expect(() => load()).toThrow(".*");
            """.trimIndent()

        assertThat(lines(VitestThrowWithoutType(), text)).containsExactly(1, 4, 5)
    }

    @Test
    fun `finds a comparison of constants and a matcher of objects with the value itself`() {
        val text =
            """
            expect(1 + 1).toBe(2);
            expect(x).toMatchObject(x);
            expect(x).toMatchObject(y);
            expect(x + 1).toBe(2);
            expect
              (x).toBe(x);
            """.trimIndent()

        assertThat(lines(VitestTrivialExpect(), text)).containsExactly(1, 2, 5)
    }

    @Test
    fun `finds a retry in only one branch and a retry from a constant of the file`() {
        val text =
            """
            const RETRIES = 2;
            const NONE = 0;
            describe("a", { retry: process.env.CI ? 3 : 0 }, () => {});
            describe("b", { retry: 0 }, () => {});
            describe("c", { retry: RETRIES }, () => {});
            describe("d", { retry: NONE }, () => {});
            describe("e", { retry: options.RETRIES }, () => {});
            """.trimIndent()

        assertThat(lines(VitestRetry(), text)).containsExactly(3, 5)
    }

    @Test
    fun `resolves the assertions of node assert imported by name, by namespace, and through strict`() {
        val text =
            """
            import assert, { strictEqual, throws, rejects } from "node:assert/strict";
            import * as nodeAssert from "node:assert";
            import { assert as chai } from "chai";
            strictEqual(x, x);
            assert.strict.equal(x, x);
            nodeAssert.deepEqual(x, x);
            chai.equal(x, x);
            assert(true);
            strictEqual(x, y);
            throws(() => load());
            throws(() => load(), TypeError);
            assert.throws(() => load(), Error);
            rejects(load());
            await rejects(load(), TypeError);
            """.trimIndent()

        assertThat(lines(NodeTestTrivialAssertion(), text)).containsExactly(4, 5, 6, 8)
        assertThat(lines(NodeTestAnyError(), text)).containsExactly(10, 12, 13)
        assertThat(lines(NodeTestAsyncWithoutAwait(), text)).containsExactly(13)
    }

    @Test
    fun `finds a focused suite of node test`() {
        assertThat(
            lines(NodeTestFocusedTest(), "suite.only(\"a\", () => {});\nsuite(\"b\", () => {});")
        ).containsExactly(1)
    }

    @Test
    fun `finds an optional call and a call in brackets of waitForTimeout`() {
        val text =
            """
            await page.waitForTimeout?.(1000);
            await page["waitForTimeout"](1000);
            await page.waitForSelector("a");
            """.trimIndent()

        assertThat(lines(PlaywrightSleep(), text, "e2e/cart.spec.ts")).containsExactly(1, 2)
    }
}

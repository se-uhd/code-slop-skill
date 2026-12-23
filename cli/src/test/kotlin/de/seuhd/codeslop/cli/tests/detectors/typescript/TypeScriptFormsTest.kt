package de.seuhd.codeslop.cli.tests.detectors.typescript

import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.detectors.Detection
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/** The forms from the second adversarial review that the TypeScript detectors find, each next to a form that passes. */
class TypeScriptFormsTest {
    @TempDir
    lateinit var root: Path

    private fun lines(
        detector: Detector,
        text: String,
        path: String = "cart.test.ts"
    ) = Detection(root).lines(detector, path, text)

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
    fun `finds a rejection of any error and a regular expression that matches any message`() {
        val text =
            """
            await expect(load()).rejects.toBeInstanceOf(Error);
            await expect(load()).rejects.toBeInstanceOf(TypeError);
            expect(value).toBeInstanceOf(Error);
            expect(() => load()).toThrow(/.*/);
            expect(() => load()).toThrow(/^.*$/);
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
}

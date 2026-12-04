package de.seuhd.codeslop.cli.tests.detectors.typescript

import de.seuhd.codeslop.cli.tests.detectors.Detection
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class NodeTestMockTimersTest {
    @TempDir
    lateinit var root: Path

    private fun lines(text: String): List<Int> =
        Detection(root).lines(NodeTestMockTimers(), "waits.test.ts", "import { mock, test } from 'node:test';\n$text")

    @Test
    fun `finds each test that enables a mock of its own, module-wide or of its context`() {
        val text =
            """
            test("connects again after 1 s", () => {
              mock.timers.enable({ apis: ["setTimeout"] });
              mock.timers.reset();
            });
            test("closes without welcome after 30 s", (t) => {
              t.mock.timers.enable({ apis: ["setTimeout"] });
            });
            test("sends the order", () => {});
            """.trimIndent()

        assertThat(lines(text)).containsExactly(3, 7)
    }

    @Test
    fun `passes one test with a mock, and a mock that the file shares`() {
        val one =
            """
            test("closes without welcome after 30 s", () => {
              mock.timers.enable({ apis: ["setTimeout"] });
            });
            test("sends the order", () => {});
            """.trimIndent()
        val shared =
            """
            before(() => mock.timers.enable({ apis: ["setTimeout"] }));
            after(() => mock.timers.reset());
            test("connects again after 1 s", () => mock.timers.tick(1_000));
            test("closes without welcome after 30 s", () => mock.timers.tick(30_000));
            """.trimIndent()

        assertThat(lines(one)).isEmpty()
        assertThat(lines(shared)).isEmpty()
    }

    @Test
    fun `reports only the mocks of the tests, not a mock of before next to them`() {
        val text =
            """
            before(() => mock.timers.enable());
            test("connects again after 1 s", (t) => t.mock.timers.enable());
            test("closes without welcome after 30 s", (t) => t.mock.timers.enable());
            """.trimIndent()

        assertThat(lines(text)).containsExactly(3, 4)
    }

    @Test
    fun `finds a beforeEach over two tests of its file or group, also inside a block`() {
        val file =
            """
            beforeEach(() => mock.timers.enable({ apis: ["setTimeout"] }));
            afterEach(() => mock.timers.reset());
            test("connects again after 1 s", () => {});
            test("closes without welcome after 30 s", () => {});
            """.trimIndent()
        val group =
            """
            describe("the welcome", () => {
              if (slow) {
                beforeEach(() => mock.timers.enable({ apis: ["setTimeout"] }));
              }
              it("closes without welcome after 30 s", () => {});
              it("reads the projects every 5 s", () => {});
            });
            """.trimIndent()
        val test =
            """
            test("the waits", async (t) => {
              if (slow) {
                t.beforeEach((t) => t.mock.timers.enable());
              }
              await t.test("connects again after 1 s", () => {});
              await t.test("closes without welcome after 30 s", () => {});
            });
            """.trimIndent()

        assertThat(lines(file)).containsExactly(2)
        assertThat(lines(group)).containsExactly(4)
        assertThat(lines(test)).containsExactly(4)
    }

    @Test
    fun `passes a beforeEach over one test, and leaves out the tests outside its group`() {
        val file =
            """
            beforeEach(() => mock.timers.enable({ apis: ["setTimeout"] }));
            afterEach(() => mock.timers.reset());
            test("closes without welcome after 30 s", () => {});
            """.trimIndent()
        val group =
            """
            it("sends the order", () => {});
            it("sends the receipt", () => {});
            describe("the welcome", () => {
              beforeEach(() => mock.timers.enable({ apis: ["setTimeout"] }));
              it("closes without welcome after 30 s", () => {});
            });
            it("sends the bill", () => {});
            it("sends the reminder", () => {});
            """.trimIndent()

        assertThat(lines(file)).isEmpty()
        assertThat(lines(group)).isEmpty()
    }

    @Test
    fun `counts the subtests of a test, and not the test whose hooks enable the mock`() {
        val subtests =
            """
            test("the waits", async (t) => {
              await t.test("connects again after 1 s", (t) => t.mock.timers.enable());
              await t.test("closes without welcome after 30 s", (t) => t.mock.timers.enable());
            });
            """.trimIndent()
        val before =
            """
            test("the waits", async (t) => {
              t.before(() => t.mock.timers.enable());
              await t.test("connects again after 1 s", () => {});
            });
            test("sends the order", (t) => t.mock.timers.enable());
            """.trimIndent()
        val each =
            """
            test("the waits", async (t) => {
              t.beforeEach((t) => t.mock.timers.enable());
              await t.test("connects again after 1 s", () => {});
            });
            """.trimIndent()

        assertThat(lines(subtests)).containsExactly(3, 4)
        assertThat(lines(before)).isEmpty()
        assertThat(lines(each)).isEmpty()
    }

    @Test
    fun `knows a test by a modifier or an alias of its import, and reports one line once`() {
        val modified =
            """
            test.only("connects again after 1 s", () => mock.timers.enable());
            it.skip("closes without welcome after 30 s", () => mock.timers.enable());
            """.trimIndent()
        val alias =
            """
            import { test as check } from "node:test";
            check("connects again after 1 s", () => mock.timers.enable());
            check("closes without welcome after 30 s", () => mock.timers.enable());
            """.trimIndent()
        val oneLine = """test("a", () => mock.timers.enable()); test("b", () => mock.timers.enable());"""

        assertThat(lines(modified)).containsExactly(2, 3)
        assertThat(lines(alias)).containsExactly(3, 4)
        assertThat(lines(oneLine)).containsExactly(2)
    }
}

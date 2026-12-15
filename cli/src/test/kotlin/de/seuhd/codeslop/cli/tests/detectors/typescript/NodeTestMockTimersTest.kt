package de.seuhd.codeslop.cli.tests.detectors.typescript

import de.seuhd.codeslop.cli.tests.detectors.Detection
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class NodeTestMockTimersTest {
    @TempDir
    lateinit var root: Path

    private fun lines(
        text: String,
        imports: String = "import { mock, test } from 'node:test';"
    ): List<Int> = Detection(root).lines(NodeTestMockTimers(), "waits.test.ts", "$imports\n$text")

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
    fun `counts the mock of before of the file as one mock next to the mocks of the tests`() {
        val one =
            """
            before(() => mock.timers.enable());
            test("connects again after 1 s", (t) => t.mock.timers.enable());
            test("sends the order", () => {});
            """.trimIndent()
        val two =
            """
            before(() => mock.timers.enable());
            test("connects again after 1 s", (t) => t.mock.timers.enable());
            test("closes without welcome after 30 s", (t) => t.mock.timers.enable());
            """.trimIndent()

        assertThat(lines(one)).containsExactly(2, 3)
        assertThat(lines(two)).containsExactly(2, 3, 4)
    }

    @Test
    fun `finds the mock that the before of each group starts, and passes one group with a before`() {
        val groups =
            """
            describe("the launcher", () => {
              before(() => mock.timers.enable({ apis: ["setTimeout"] }));
              after(() => mock.timers.reset());
              it("connects again after 1 s", () => mock.timers.tick(1_000));
            });
            describe("the projects", () => {
              before(() => mock.timers.enable({ apis: ["setInterval"] }));
              after(() => mock.timers.reset());
              it("reads the projects every 5 s", () => mock.timers.tick(5_000));
            });
            """.trimIndent()
        val one =
            """
            describe("the launcher", () => {
              before(() => mock.timers.enable({ apis: ["setTimeout", "setInterval"] }));
              after(() => mock.timers.reset());
              it("connects again after 1 s", () => mock.timers.tick(1_000));
              it("reads the projects every 5 s", () => mock.timers.tick(5_000));
            });
            """.trimIndent()

        assertThat(lines(groups)).containsExactly(3, 8)
        assertThat(lines(one)).isEmpty()
    }

    @Test
    fun `finds a hook of each test over two tests of its file or group, also inside a block`() {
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
        val afterEach =
            """
            afterEach(() => {
              mock.timers.reset();
              mock.timers.enable({ apis: ["setTimeout"] });
            });
            test("connects again after 1 s", () => {});
            test("closes without welcome after 30 s", () => {});
            """.trimIndent()

        assertThat(lines(file)).containsExactly(2)
        assertThat(lines(group)).containsExactly(4)
        assertThat(lines(test)).containsExactly(4)
        assertThat(lines(afterEach)).containsExactly(4)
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
    fun `does not report a beforeEach of a group without tests next to the mocks of two tests`() {
        val text =
            """
            test("connects again after 1 s", () => mock.timers.enable());
            test("closes without welcome after 30 s", () => mock.timers.enable());
            describe("the projects", () => {
              beforeEach(() => mock.timers.enable());
            });
            """.trimIndent()

        assertThat(lines(text)).containsExactly(2, 3)
    }

    @Test
    fun `counts the subtests of a test, and the before of a test as one mock`() {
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
        assertThat(lines(before)).containsExactly(3, 6)
        assertThat(lines(each)).isEmpty()
    }

    @Test
    fun `does not take a test of a regular expression for a test, only a test of node test or of a context`() {
        val regex =
            """
            describe("the parser", () => {
              beforeEach(() => mock.timers.enable({ apis: ["setTimeout"] }));
              it("matches the name", () => {
                const pattern = /name/;
                assert.ok(pattern.test("the name"));
                assert.ok([/the/, /name/].every((p) => p.test("the name")));
              });
            });
            """.trimIndent()
        val context =
            """
            test("the waits", async (ctx) => {
              ctx.beforeEach(() => mock.timers.enable());
              const t = /order/;
              await ctx.test("sends the order", () => assert.ok(t.test("the order")));
            });
            """.trimIndent()
        val members =
            """
            import nodeTest from "node:test";
            nodeTest.describe("the welcome", () => {
              nodeTest.beforeEach(() => mock.timers.enable());
              nodeTest.it("closes without welcome after 30 s", () => {});
              nodeTest.it("reads the projects every 5 s", () => {});
            });
            """.trimIndent()

        assertThat(lines(regex)).isEmpty()
        assertThat(lines(context)).isEmpty()
        assertThat(lines(members)).containsExactly(4)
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
        val default =
            """
            import check from "node:test";
            check("the waits", (t) => {
              t.beforeEach(() => mock.timers.enable());
              t.test("connects again after 1 s", () => {});
              t.test("closes without welcome after 30 s", () => {});
            });
            """.trimIndent()
        val oneLine = """test("a", () => mock.timers.enable()); test("b", () => mock.timers.enable());"""

        assertThat(lines(modified)).containsExactly(2, 3)
        assertThat(lines(alias)).containsExactly(3, 4)
        assertThat(lines(default)).containsExactly(4)
        assertThat(lines(oneLine)).containsExactly(2)
    }

    @Test
    fun `counts a skipped test or group, because a skip is temporary and the test runs again later`() {
        val text =
            """
            it.skip("connects again after 1 s", () => mock.timers.enable());
            it("closes without welcome after 30 s", { skip: true }, () => mock.timers.enable());
            describe.skip("the projects", () => {
              before(() => mock.timers.enable());
              it("reads the projects every 5 s", () => {});
            });
            """.trimIndent()

        assertThat(lines(text)).containsExactly(2, 3, 5)
    }

    @Test
    fun `finds one test, hook, or enable in a loop or in the callback of forEach or map`() {
        val forOf =
            """
            for (const delay of [1_000, 2_000]) {
              test("connects again after " + delay, (t) => t.mock.timers.enable());
            }
            """.trimIndent()
        val oneLine = """for (const delay of [1_000, 2_000]) test("waits " + delay, (t) => t.mock.timers.enable());"""
        val forEach =
            """
            [1_000, 2_000].forEach((delay) => {
              test("connects again after " + delay, (t) => t.mock.timers.enable());
            });
            """.trimIndent()
        val map = """const runs = [1_000, 2_000].map((ms) => test("waits " + ms, (t) => t.mock.timers.enable()));"""
        val each =
            """
            beforeEach(() => mock.timers.enable());
            for (const delay of [1_000, 2_000]) {
              test("connects again after " + delay, () => {});
            }
            """.trimIndent()
        val inside =
            """
            test("connects again after 1 s and then after 2 s", () => {
              let tries = 2;
              while (tries-- > 0) {
                mock.timers.enable();
                mock.timers.reset();
              }
            });
            """.trimIndent()

        assertThat(lines(forOf)).containsExactly(3)
        assertThat(lines(oneLine)).containsExactly(2)
        assertThat(lines(forEach)).containsExactly(3)
        assertThat(lines(map)).containsExactly(2)
        assertThat(lines(each)).containsExactly(2)
        assertThat(lines(inside)).containsExactly(5)
    }

    @Test
    fun `passes one test after a call of Symbol for and in a do loop with false, which runs once`() {
        val symbol =
            """
            const key = Symbol.for("launcher")
            test("connects again after 1 s", (t) => t.mock.timers.enable())
            """.trimIndent()
        val once =
            """
            do {
              test("connects again after 1 s", (t) => t.mock.timers.enable());
            } while (false);
            """.trimIndent()

        assertThat(lines(symbol)).isEmpty()
        assertThat(lines(once)).isEmpty()
    }

    @Test
    fun `passes a loop of tests without a mock next to one test with a mock`() {
        val text =
            """
            for (const delay of [1_000, 2_000]) {
              test("connects again after " + delay, () => {});
            }
            test("closes without welcome after 30 s", (t) => t.mock.timers.enable());
            """.trimIndent()

        assertThat(lines(text)).isEmpty()
    }

    @Test
    fun `finds the mock of node test under an alias, and passes a mock of another module`() {
        val text =
            """
            test("connects again after 1 s", () => {
              nodeMock.timers.enable({ apis: ["setTimeout"] });
              nodeMock.timers.reset();
            });
            test("closes without welcome after 30 s", () => nodeMock.timers.enable());
            """.trimIndent()
        val other =
            """
            import { mock } from "./fakes.js";
            test("connects again after 1 s", () => mock.timers.enable());
            test("closes without welcome after 30 s", () => mock.timers.enable());
            """.trimIndent()

        assertThat(lines(text, """import { mock as nodeMock, test } from "node:test";""")).containsExactly(3, 6)
        assertThat(lines(other, """import { test } from "node:test";""")).isEmpty()
    }
}

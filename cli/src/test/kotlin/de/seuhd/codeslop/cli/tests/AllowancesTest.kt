package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.check.ExemptionComment
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class AllowancesTest {
    private fun allowances(text: String) =
        Allowances(
            SourceFile("src/test/kotlin/ATest.kt", Languages.byId("kotlin")!!, text),
            ExemptionComment(emptyList(), setOf("fixed-sleep", "always-passing-test"))
        )

    private fun Allowances.covered(
        rule: String,
        text: String
    ) = (1..text.split('\n').size).filter { covers(rule, it) }

    private fun covered(text: String) = allowances(text).covered("fixed-sleep", text)

    private fun heads(
        path: String,
        language: String,
        text: String
    ) = Allowances(
        SourceFile(path, Languages.byId(language)!!, text),
        ExemptionComment(emptyList(), setOf("fixed-sleep", "always-passing-test", "skip-without-reason")),
        classBodies = false
    ).covered("skip-without-reason", text)

    @Test
    fun `covers only its own line after code`() {
        val text = "Thread.sleep(1) // code-slop: allow fixed-sleep the fake has no clock hook\nThread.sleep(2)\n"

        assertThat(covered(text)).containsExactly(1)
        assertThat(allowances(text).covered("always-passing-test", text)).isEmpty()
    }

    @Test
    fun `covers the next statement and the block that it opens`() {
        val text =
            """
            // code-slop: allow fixed-sleep waits for the timer of the library
            @Suppress("x")

            fun a() {
                Thread.sleep(1)
            }
            fun b() {
            }
            """.trimIndent()

        assertThat(covered(text)).containsExactly(1, 2, 3, 4, 5, 6)
    }

    @Test
    fun `covers a statement over several lines`() {
        val call =
            "// code-slop: allow fixed-sleep the server answers late on purpose\ncall(\n    a,\n    b\n)\n" +
                "other()\n"
        val block =
            "// code-slop: allow fixed-sleep the server answers late on purpose\nassertThat(\n    x\n).satisfies {\n" +
                "    Thread.sleep(1)\n}\nThread.sleep(2)\n"
        val open = "// code-slop: allow fixed-sleep the server answers late on purpose\ncall(\n    a"
        val bare =
            "// code-slop: allow fixed-sleep the server answers late on purpose\n{\n    Thread.sleep(1)\n}\n" +
                "Thread.sleep(2)\n"

        assertThat(covered(call)).containsExactly(1, 2, 3, 4, 5)
        assertThat(covered(block)).containsExactly(1, 2, 3, 4, 5, 6)
        assertThat(covered(open)).containsExactly(1, 2)
        assertThat(covered(bare)).containsExactly(1, 2, 3, 4)
    }

    @Test
    fun `starts the statement at an annotation that opens a block`() {
        val text =
            """
            // code-slop: allow fixed-sleep the fake server answers late
            @Test fun a() {
                prepare()
                Thread.sleep(1)
            }
            Thread.sleep(2)
            """.trimIndent()

        assertThat(covered(text)).containsExactly(1, 2, 3, 4, 5)
    }

    @Test
    fun `covers only its own line when no statement follows`() {
        assertThat(covered("// code-slop: allow fixed-sleep the fake server answers late\n\n")).containsExactly(1)
        assertThat(
            covered("val a = 1\n// code-slop: allow fixed-sleep the fake server answers late")
        ).containsExactly(2)
    }

    @Test
    fun `covers a statement on the last line of the file`() {
        assertThat(
            covered("// code-slop: allow fixed-sleep the fake server answers late\nThread.sleep(1)")
        ).containsExactly(1, 2)
    }

    @Test
    fun `covers the statement after a directive inside a block comment`() {
        val text =
            "/*\n * code-slop: allow fixed-sleep the fake server answers late\n */\nThread.sleep(1)\n" +
                "Thread.sleep(2)\n"

        assertThat(covered(text)).containsExactly(2, 3, 4)
    }

    @Test
    fun `covers the whole file with allow-file and several rules with one directive`() {
        val file = "val a = 1\n// code-slop: allow-file fixed-sleep the file tests a real server\nval b = 2\n"
        val both =
            "Thread.sleep(1) // code-slop: allow fixed-sleep, always-passing-test the fake has no clock hook\n" +
                "Thread.sleep(2)\n"

        assertThat(covered(file)).containsExactly(1, 2, 3, 4)
        assertThat(allowances(both).covered("always-passing-test", both)).containsExactly(1)
        assertThat(covered(both)).containsExactly(1)
    }

    @Test
    fun `accepts a reason of two words in a block comment`() {
        val text =
            "Thread.sleep(1) /* code-slop: allow fixed-sleep fake server */\n" +
                "Thread.sleep(2) /* code-slop: allow fixed-sleep fake */\n"

        assertThat(covered(text)).containsExactly(1)
        assertThat(allowances(text).invalid.map { it.line }).containsExactly(2)
    }

    @Test
    fun `refuses an unknown rule and a reason without two words`() {
        val text =
            """
            // code-slop: allow X99 the rule does not exist
            // code-slop: allow fixed-sleep a b
            // code-slop: allow fixed-sleep
            // code-slop: allow fixed-sleep one
            /* code-slop: allow fixed-sleep */
            // no directive here
            Thread.sleep(1)
            """.trimIndent()

        assertThat(allowances(text).invalid.map { it.line }).containsExactly(1, 2, 3, 4, 5)
        assertThat(covered(text)).isEmpty()
    }

    @Test
    fun `accepts a reason on the next lines of the comment, and covers the statement after the comment`() {
        val line = "// code-slop: allow fixed-sleep\n// the fake has no clock hook\nThread.sleep(1)\nThread.sleep(2)\n"
        val block = "/* code-slop: allow fixed-sleep\n   the reason is on the next line */\nThread.sleep(1)\nfoo()\n"

        assertThat(covered(line)).containsExactly(1, 2, 3)
        assertThat(covered(block)).containsExactly(1, 2, 3)
        assertThat(allowances(line).invalid + allowances(block).invalid).isEmpty()
        assertThat(allowances(line).unused(setOf("fixed-sleep")).map { it.line }).containsExactly(1)
    }

    @Test
    fun `ends a statement at the partner of its first bracket, with a string that holds a parenthesis`() {
        val text =
            "// code-slop: allow fixed-sleep the server answers late on purpose\n" +
                "val p = Regex(\"\"\"d=\"([^\"]+)\"\"\"\").find(read())\nThread.sleep(1)\n"

        assertThat(covered(text)).containsExactly(1, 2)
    }

    @Test
    fun `covers only the head of a class or a describe block without class bodies`() {
        val kotlin =
            "// code-slop: allow skip-without-reason one exemption above the class\n@Tag(\"x\")\ninternal class A(\n" +
                "    val b: Int\n) {\n    @Disabled\n    fun c() {}\n}\n"
        val script =
            "// code-slop: allow skip-without-reason the first test needs a browser\ndescribe(\"a\", () => {\n" +
                "  it.skip(\"b\");\n});\n"
        val function = "// code-slop: allow skip-without-reason the test waits for issue 42\nfun c() {\n    skip()\n}\n"
        val bare = "// code-slop: allow skip-without-reason the test waits for issue 42\nclass A\nfun c() {\n}\n"

        assertThat(heads("src/test/kotlin/ATest.kt", "kotlin", kotlin)).containsExactly(1, 2, 3, 4, 5)
        assertThat(heads("a.test.ts", "typescript", script)).containsExactly(1, 2)
        assertThat(heads("src/test/kotlin/CTest.kt", "kotlin", function)).containsExactly(1, 2, 3, 4)
        assertThat(heads("src/test/kotlin/DTest.kt", "kotlin", bare)).containsExactly(1, 2)
        assertThat(
            allowances(kotlin.replace("skip-without-reason", "fixed-sleep")).covered("fixed-sleep", kotlin)
        ).hasSize(8)
    }

    @Test
    fun `reports each rule of an exemption that did not cover a finding, at the line of its comment`() {
        val text =
            "val a = 1\n// code-slop: allow fixed-sleep, always-passing-test the fake has no clock hook\n" +
                "Thread.sleep(1)\n" +
                "// code-slop: allow-file always-passing-test the file checks a real server\n"
        val allowances = allowances(text)

        allowances.covers("fixed-sleep", 3)

        assertThat(allowances.unused(setOf("fixed-sleep", "always-passing-test")).map { it.line }).containsExactly(2, 4)
        assertThat(allowances.unused(setOf("fixed-sleep")).map { it.line }).isEmpty()
        assertThat(allowances.unused(setOf("always-passing-test")).first().message).contains("always-passing-test")
        assertThat(
            allowances(text).unused(setOf("fixed-sleep", "always-passing-test")).first().message
        ).contains("always-passing-test, fixed-sleep")
    }
}

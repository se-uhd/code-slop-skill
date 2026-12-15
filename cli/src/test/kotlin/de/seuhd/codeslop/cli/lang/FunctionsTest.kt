package de.seuhd.codeslop.cli.lang

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/** The named functions of each language with their bodies, and the calls to them. */
class FunctionsTest {
    private fun file(
        path: String,
        text: String
    ) = SourceFile(path, Languages.of(path) { text }!!, text)

    private fun bodies(
        path: String,
        text: String
    ): List<Pair<String, String>> {
        val file = file(path, text)
        return file.functions.map { it.name to file.text.substring(it.body.first, it.body.last + 1) }
    }

    @Test
    fun `finds the functions of the shell in each form, also with the brace on the next line`() {
        val text =
            $$"""
            output_has() {
                [[ $output == *"$1"* ]] || return 1
            }
            function in_container {
                [[ -f /.dockerenv ]]
            }
            function cleanup() { rm -f out; }
            stub ()
            {
                echo stub
            }
            echo done
            """.trimIndent()

        assertThat(bodies("tests/helper.bash", text)).containsExactly(
            "output_has" to $$"{\n    [[ $output == *\"$1\"* ]] || return 1\n}",
            "in_container" to "{\n    [[ -f /.dockerenv ]]\n}",
            "cleanup" to "{ rm -f out; }",
            "stub" to "{\n    echo stub\n}"
        )
    }

    @Test
    fun `finds a function of Kotlin with a block or an expression, also with a receiver or type parameters`() {
        val text =
            """
            fun check(total: Int) {
                assertThat(total).isEqualTo(3)
            }
            private fun Response.requireStatus(
                expected: Int
            ): Unit = assertThat(status).isEqualTo(expected)
            fun <T> same(a: T, b: T) = assertThat(a).isEqualTo(b)
            interface Checks {
                fun check()
            }
            fun `a test`() {}
            """.trimIndent()

        assertThat(bodies("src/test/kotlin/CartTest.kt", text)).containsExactly(
            "check" to "{\n    assertThat(total).isEqualTo(3)\n}",
            "requireStatus" to "assertThat(status).isEqualTo(expected)",
            "same" to "assertThat(a).isEqualTo(b)"
        )
    }

    @Test
    fun `finds the functions and methods of Go, of Swift, and of TypeScript`() {
        val go = "func check(t *testing.T) {\n\tt.Fatal()\n}\nfunc (s *suite) same[T any](x T) {}\nfunc asm()\n"
        val swift = "func check<T>(_ x: T) throws -> Bool {\n    XCTAssertTrue(true)\n}\n"
        val typescript =
            "export function check(x: number): void {\n  assert.ok(x)\n}\n" +
                "const ok = async (res: Response) => expect(res.ok).toBe(true)\n" +
                "let same = x => {\n  assert.equal(x, x)\n}\n" +
                "const expectOk = (call: { ok: () => boolean }) => {\n  expect(call.ok()).toBe(true)\n}\n" +
                "function only(x: string): void;\nrun(function inner() )\n"

        assertThat(bodies("check_test.go", go)).containsExactly("check" to "{\n\tt.Fatal()\n}", "same" to "{}")
        assertThat(bodies("Tests/CheckTests.swift", swift)).containsExactly(
            "check" to "{\n    XCTAssertTrue(true)\n}"
        )
        assertThat(bodies("check.test.ts", typescript)).containsExactly(
            "check" to "{\n  assert.ok(x)\n}",
            "ok" to "async (res: Response) => expect(res.ok).toBe(true)",
            "same" to "x => {\n  assert.equal(x, x)\n}",
            "expectOk" to "(call: { ok: () => boolean }) => {\n  expect(call.ok()).toBe(true)\n}"
        )
    }

    @Test
    fun `does not find a function in a language without a pattern of functions, or one at the end of a file`() {
        assertThat(bodies("test_cart.py", "def check(x):\n    assert x\n")).isEmpty()
        assertThat(bodies("src/test/kotlin/CartTest.kt", "fun check() =")).isEmpty()
    }

    @Test
    fun `finds the calls of the shell commands of the names, not their declarations or a run of them`() {
        val text =
            $$"""
            load helper
            output_has () {
                [[ $output == *x* ]]
            }
            @test "greets" {
                run output_has hello
                output_has hello
                ! output_has bye
                x=$(output_has hello)
                other hello
            }
            """.trimIndent()
        val file = file("tests/a.bats", text)

        val calls = Functions.calls(file, setOf("output_has"))

        assertThat(calls.map { it.first to file.lineOf(it.second) }).containsExactly(
            "output_has" to 7,
            "output_has" to 8
        )
        assertThat(calls.map { file.text.substring(it.second).take("output_has".length) }).containsOnly("output_has")
        assertThat(Functions.calls(file, emptySet())).isEmpty()
    }

    @Test
    fun `finds the calls of the names in another language on no object or the current one, not on another one`() {
        val text =
            """
            fun check(x: Int) = assertThat(x).isEqualTo(1)
            fun total() {
                check(1)
                response.check(2)
                this.check(3)
                other(4)
            }
            """.trimIndent()
        val file = file("src/test/kotlin/CartTest.kt", text)

        assertThat(Functions.calls(file, setOf("check")).map { file.lineOf(it.second) }).containsExactly(3, 5)
    }
}

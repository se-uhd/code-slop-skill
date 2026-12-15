package de.seuhd.codeslop.cli.mutation.shell

import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource

/**
 * The mutation operators of the shell sampler, with real cases from `mac/agent.sh` and `lib/mac-report.jq` of
 * seuhd-infra at 1181d5c. Each mutant changes one place in the code, and no mutant changes a string, a comment, or an
 * awk or perl program.
 */
class SamplerOperatorsTest {
    private fun mutants(
        path: String,
        text: String
    ): List<Pair<String, String>> {
        val file = SourceFile(path, checkNotNull(Languages.of(path) { text }), text)
        return SamplerOperators.of(file).map { mutation ->
            val mutated = mutation.apply(text)
            mutation.operator to mutated.lines()[file.lineOf(mutation.start) - 1].trim()
        }
    }

    @ParameterizedTest(name = "{1}")
    @MethodSource("cases")
    fun `changes one place of the code with each operator of the language`(
        path: String,
        text: String,
        expected: List<Pair<String, String>>
    ) {
        assertThat(mutants(path, text)).containsExactlyElementsOf(expected)
    }

    @Test
    fun `mutates a jq program in a shell script with the operators of jq, and an awk program with none`() {
        val script =
            $$"f() {\n    jq -c '.[0] // empty' <<<\"$1\" || return 1\n" +
                "    awk '{ if (a || b) print }' f || log failed\n}\n"

        assertThat(mutants(SHELL, script)).containsExactly(
            "alternative" to $$"jq -c '.[0]' <<<\"$1\" || return 1",
            "guard" to $$"jq -c '.[0] // empty' <<<\"$1\" || : return 1",
            "ret" to $$"jq -c '.[0] // empty' <<<\"$1\" || return 0",
            "guard" to "awk '{ if (a || b) print }' f || : log failed"
        )
    }

    @Test
    fun `does not add a guard to true, or inside a test or arithmetic, also nested or open to the end`() {
        val script =
            $$"[[ $a == 1 || b == 2 ]] || log one\n" +
                "(( (a) > 1 || b )) || log two\n" +
                "f || true\n" +
                "(( a || b\nc || log three\n"
        val open = $$"g || log four\n[[ $a || b\nc || log five\n"

        assertThat(mutants(SHELL, script)).containsExactly(
            "guard" to $$"[[ $a == 1 || b == 2 ]] || : log one",
            "guard" to "(( (a) > 1 || b )) || : log two"
        )
        assertThat(mutants(SHELL, open)).containsExactly("guard" to "g || : log four")
    }

    @Test
    fun `deletes an alternative of jq only with its operand, also at the start of a module`() {
        assertThat(mutants(JQ, "  // 1\n")).containsExactly("alternative" to "")
        assertThat(mutants(JQ, "(.a // )\n")).isEmpty()
        assertThat(mutants(JQ, ".a // .b  | .c\n")).containsExactly("alternative" to ".a  | .c")
    }

    @Test
    fun `adds 1 to each number that limits a range of jq, past a call with its own arguments`() {
        assertThat(mutants(JQ, "range(f(1; 2); 5)\n")).containsExactly("limit" to "range(f(1; 2); 6)")
        assertThat(mutants(JQ, "range(1; 10)\n")).containsExactly(
            "limit" to "range(2; 10)",
            "limit" to "range(1; 11)"
        )
        assertThat(mutants(JQ, "range(1; 10\n")).isEmpty()
        assertThat(mutants(JQ, "select(.a\n")).isEmpty()
    }

    companion object {
        private const val SHELL = "lib/a.sh"
        private const val JQ = "lib/a.jq"
        private val none = emptyList<Pair<String, String>>()

        @JvmStatic
        fun cases(): List<Arguments> =
            listOf(
                Arguments.of(
                    SHELL,
                    $$"[ -n \"$1\" ] && [[ -z $x ]]\n",
                    listOf("nz" to $$"[ -z \"$1\" ] && [[ -z $x ]]", "nz" to $$"[ -n \"$1\" ] && [[ -n $x ]]")
                ),
                Arguments.of(
                    SHELL,
                    "run || fail \"the run failed\"\n",
                    listOf("guard" to "run || : fail \"the run failed\"")
                ),
                Arguments.of(SHELL, "run ||\n    log x\n", listOf("guard" to ": log x")),
                Arguments.of(SHELL, $$"a || true\nb || status=$?\nc || x+=(y)\n((a || b))\n[[ $a || b ]]\n", none),
                Arguments.of(SHELL, "return 1\nreturn 10\n", listOf("ret" to "return 0")),
                Arguments.of(
                    SHELL,
                    $$"[ \"$a\" -eq 1 ] || [ \"$b\" -ne 2 ]\n",
                    listOf(
                        "eq" to $$"[ \"$a\" -ne 1 ] || [ \"$b\" -ne 2 ]",
                        "eq" to $$"[ \"$a\" -eq 1 ] || [ \"$b\" -eq 2 ]"
                    )
                ),
                Arguments.of(SHELL, "echo \"|| log x\" # return 1\n", none),
                Arguments.of(
                    JQ,
                    "select(.a <= 64 and .b > 0)\n",
                    listOf(
                        "select" to ".",
                        "boundary" to "select(.a < 64 and .b > 0)",
                        "boundary" to "select(.a <= 64 and .b >= 0)"
                    )
                ),
                Arguments.of(JQ, ".a or .b | {or: 1} | .or\n", listOf("and" to ".a and .b | {or: 1} | .or")),
                Arguments.of(
                    JQ,
                    ".x // \"-\" | .y // (.z | 1), 2\n",
                    listOf("alternative" to ".x | .y // (.z | 1), 2", "alternative" to ".x // \"-\" | .y, 2")
                ),
                Arguments.of(
                    JQ,
                    "map(.a) | unique_by(.name) | .[0:64] | [range(1; 5)]\n",
                    listOf(
                        "unique" to "map(.a) | unique | .[0:64] | [range(1; 5)]",
                        "limit" to "map(.a) | unique_by(.name) | .[1:64] | [range(1; 5)]",
                        "limit" to "map(.a) | unique_by(.name) | .[0:65] | [range(1; 5)]",
                        "limit" to "map(.a) | unique_by(.name) | .[0:64] | [range(2; 5)]",
                        "limit" to "map(.a) | unique_by(.name) | .[0:64] | [range(1; 6)]"
                    )
                ),
                Arguments.of(
                    JQ,
                    "test(\"\\\\A[0-9]+\\\\z\") # < or\n",
                    listOf("anchor" to "test(\"[0-9]+\\\\z\") # < or", "anchor" to "test(\"\\\\A[0-9]+\") # < or")
                )
            )
    }
}

package de.seuhd.codeslop.cli.lang.jq

import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

/** Calls of jq in a shell file, with the filter in the argument of jq. */
class JqCallsTest {
    private fun file(text: String) = SourceFile("tests/x.bats", Languages.byId("shell")!!, text)

    private fun calls(text: String): List<JqCall> = JqCalls.of(file(text))

    private fun filter(call: JqCall): String = call.program.file.text

    @Test
    fun `reads the filter, the options, and the directories of the calls of seuhd-infra, also over several lines`() {
        val text =
            $$"""
            @test "the VM keeps the section" {
                [ "$(jq -cS -L "$SOURCE_DIR/lib" --argjson services "$SECTION" \
                    'include "mac-report"; .services = $services | report | .services' \
                    "$SOURCE_DIR/tests/fixtures/mac-report.json")" = "$(sorted "$SECTION")" ]
                [ "$(jq -cnS -L "$SOURCE_DIR/lib" --argjson detail "$DETAIL" 'include "mac-report";
                    {verb: "brew"} + $detail | command')" = "$(sorted "$DETAIL")" ]
                [ "$(sorted "$(jq -c -L "$SOURCE_DIR/lib" 'include "mac-report"; report' <<<"$REPORT")")" = x ]
            }
            """.trimIndent()
        val file = file(text)

        val calls = JqCalls.of(file)

        assertThat(calls.map { filter(it) }).containsExactly(
            $$"include \"mac-report\"; .services = $services | report | .services",
            $$"include \"mac-report\";\n        {verb: \"brew\"} + $detail | command",
            "include \"mac-report\"; report"
        )
        assertThat(calls.map { it.options })
            .containsExactly(setOf("c", "S", "argjson"), setOf("c", "n", "S", "argjson"), setOf("c"))
        assertThat(calls.flatMap { it.libraries }.map { text.substring(it.start, it.end) }.distinct())
            .containsExactly($$"\"$SOURCE_DIR/lib\"")
        val program = calls.first().program
        assertThat(text.substring(program.offset)).startsWith("include \"mac-report\"; .services")
        assertThat(calls.map { file.lineOf(it.command.start) }).containsExactly(2, 5, 7)
    }

    @Test
    fun `skips the values of options and redirections, and reads options after the filter`() {
        val text =
            $$"jq --arg a '.x' --argjson b 1 --slurpfile c f.json --rawfile d f.txt --indent 2 <<<\"$x\" < in.json " +
                "2>/dev/null '.a == 1' f.json -e\n"

        val call = calls(text).single()

        assertThat(filter(call)).isEqualTo(".a == 1")
        assertThat(call.options).containsExactlyInAnyOrder("arg", "argjson", "slurpfile", "rawfile", "indent", "e")
        assertThat(call.checks).isTrue()
    }

    @Test
    fun `reads each form of a directory of modules and of the exit status`() {
        val calls = calls("jq -L lib --library-path other --exit-status -n '1'\njq -n -- -1\n")

        assertThat(calls.first().libraries.map { it.value }).containsExactly("lib", "other")
        assertThat(calls.first().checks).isTrue()
        assertThat(filter(calls.last())).isEqualTo("-1")
        assertThat(calls.last().checks).isFalse()
    }

    @Test
    fun `finds jq after run, a negation, an assignment, a reserved word, and by its path, but not behind a wrapper`() {
        val text =
            "run jq -e .a f\nrun ! jq -e .b f\n! jq -e .c f\nX=1 /usr/bin/jq -e .d f\nif jq -e .e f; then :; fi\n" +
                "echo jq\njq\nrun -1 jq .f\nenv LC_ALL=C jq -e .g f\n"

        val calls = calls(text)

        assertThat(calls.map { filter(it) }).containsExactly(".a", ".b", ".c", ".d", ".e", ".f")
        assertThat(calls.map { it.inverted }).containsExactly(false, true, true, false, false, false)
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "jq -f lib/report.jq in.json",
            "jq --from-file lib/report.jq in.json",
            $$"jq \".[\\\"$key\\\"]\" f",
            $$"jq '.a'\"$b\" f",
            $$"jq $FILTER f"
        ]
    )
    fun `does not read a call with a filter from a file or from a word with an expansion`(line: String) {
        assertThat(calls(line + "\n")).isEmpty()
    }

    @Test
    fun `reads a filter in double quotes without an expansion and a filter without quotes`() {
        val calls = calls("jq \".a == 1\" f\njq .commands f\n")

        assertThat(calls.map { filter(it) }).containsExactly(".a == 1", ".commands")
        assertThat(calls.map { it.program.offset }).containsExactly(4, "jq \".a == 1\" f\njq ".length)
    }

    @Test
    fun `reads a call behind the head of a function or a reserved word`() {
        val text =
            "setup() { jq -L lib 'include \"m\"; f' x; }\nfunction other { jq -L lib '.a' x; }\n" +
                "if true; then jq '.b' x; fi\nif false; then :; elif jq '.c' x; then :; fi\ntime -p jq '.d' x\n"

        assertThat(calls(text).map { filter(it) }).containsExactly("include \"m\"; f", ".a", ".b", ".c", ".d")
    }

    @Test
    fun `reads an unquoted substitution with a blank as one directory of -L, as the shell does`() {
        val call = calls($$"jq -L $(dirname \"$BATS_TEST_FILENAME\")/../lib 'include \"m\"; f' x\n").single()

        assertThat(call.libraries.map { it.unquoted }).containsExactly($$"$(dirname $BATS_TEST_FILENAME)/../lib")
    }
}

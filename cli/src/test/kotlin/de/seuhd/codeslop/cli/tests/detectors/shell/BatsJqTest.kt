package de.seuhd.codeslop.cli.tests.detectors.shell

import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.Detectors
import de.seuhd.codeslop.cli.tests.detectors.RepositoryScan
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Path

/**
 * Bats tests and the jq modules that they run, as `tests/mac-agent.bats` of seuhd-infra runs
 * `lib/mac-report.jq` with `jq -L "$SOURCE_DIR/lib" 'include "mac-report"; ...'` on 2026-12-03.
 */
class BatsJqTest {
    @TempDir
    lateinit var root: Path

    private val module =
        """
        # The reports of the Macs.
        def SCHEMA: 3;
        def report: {schema: SCHEMA, sections: [.sections[] | select(. != "")]};
        def missing: "the report of the Mac has no section of services";
        """.trimIndent()

    private val production =
        mapOf("lib/mac-report.jq" to module, "mac/agent.sh" to "echo 'the agent sent the report'\n")

    private fun errors(
        rule: String,
        test: String,
        files: Map<String, String> = production,
        detectors: List<Detector> = Detectors.all
    ): List<Int> = RepositoryScan(root, detectors = detectors).errors(rule, "tests/mac-agent.bats", test, files)

    private fun candidates(
        rule: String,
        test: String,
        files: Map<String, String> = production
    ): List<Int> = RepositoryScan(root).candidates(rule, "tests/mac-agent.bats", test, files)

    @Test
    fun `takes the strings of a module of jq as production text of a test of the shell`() {
        val test =
            $$"""
            @test "the VM names a report without services" {
                run jq -nr -L "$SOURCE_DIR/lib" 'include "mac-report"; missing'
                [ "$output" = "the report of the Mac has no section of services" ]
                [ "$(cat sent)" = "the agent sent the report" ]
            }
            """.trimIndent()

        assertThat(errors("fragile-test", test)).containsExactly(3, 4)
        assertThat(candidates("fragile-test", test)).isEmpty()
    }

    @Test
    fun `finds a call of jq with -e whose filter compares a value with itself`() {
        val test =
            $$"""
            @test "the report holds its schema" {
                jq -e -n '"x" as $x | $x == $x'
                run jq --exit-status '.schema as $s | ($s == $s)' report.json
                [ "$status" -eq 0 ]
                jq -e \
                    '.a == .a' report.json
                ! jq -e '. == .' report.json
                jq -n '. == .'
                jq -e '.schema == 3' report.json
                jq -e '.a == .a and .ok' report.json
            }
            """.trimIndent()

        assertThat(errors("neverfail-test", test, detectors = listOf(BatsJqSelfComparison()))).containsExactly(2, 3, 5)
    }

    @Test
    fun `takes a call of jq that its own negation inverts as no self comparison, but not one in a negated group`() {
        val test =
            """
            @test "the report holds no schema" {
                ! jq -e '. == .' report.json
                ! { echo; jq -e '. == .' report.json; }
            }
            """.trimIndent()

        assertThat(errors("neverfail-test", test, detectors = listOf(BatsJqSelfComparison()))).containsExactly(3)
    }

    @Test
    fun `finds a call of jq that compares a value with itself in a command substitution, which no bang inverts`() {
        val test =
            """
            @test "the report holds its schema" {
                schema=$(jq -e '. == .' report.json)
            }
            """.trimIndent()

        assertThat(errors("neverfail-test", test, detectors = listOf(BatsJqSelfComparison()))).containsExactly(2)
    }

    @Test
    fun `finds an expected value that a function of a production module computes, as a candidate`() {
        val test =
            $$"""
            @test "the summary names the report" {
                run bin/mac-check
                [ "$output" = "$(jq -c -L "$SOURCE_DIR/lib" 'include "mac-report"; report' in.json)" ]
                [[ $output == *"$(jq -c -L lib 'import "mac-report" as m; m::report' in.json)"* ]] || false
                assert_equal "$output" "$(jq -n -L lib 'include "mac-report"; SCHEMA')"
                assert_output --partial "$(jq -c -L lib 'include "mac-report"; report' in.json)"
                [ "$output" = \
                    "$(jq -c -L "$SOURCE_DIR/lib" 'include "mac-report"; report' in.json)" ]
            }
            """.trimIndent()

        assertThat(candidates("production-logic-in-test", test)).containsExactly(3, 4, 5, 6, 7)
    }

    @ParameterizedTest
    @ValueSource(strings = [$$"$BATS_TEST_DIRNAME/../lib", $$"${BATS_TEST_DIRNAME}/../lib"])
    fun `finds a module in a directory of -L relative to the directory of the test`(library: String) {
        val test =
            "@test \"x\" {\n    run bin/mac-check\n" +
                $$"    [ \"$output\" = \"$(jq -c -L \"$$library\" 'include \"mac-report\"; report' in.json)\" ]\n}\n"

        assertThat(candidates("production-logic-in-test", test)).containsExactly(3)
    }

    @Test
    fun `finds a module of -L relative to the directory of the test in a helper of a subfolder`() {
        val helper =
            $$"assert_report() {\n    [ \"$output\" = \"$(jq -c -L \"$BATS_TEST_DIRNAME/../lib\" " +
                "'include \"mac-report\"; report' in.json)\" ]\n}\n"
        val test =
            "setup() {\n    load helpers/common\n}\n\n@test \"x\" {\n    run bin/mac-check\n    assert_report\n}\n"
        val files = production + mapOf("tests/helpers/common.bash" to helper, "tests/mac-agent.bats" to test)

        val found = RepositoryScan(root).scan(files, listOf("tests/mac-agent.bats")).candidates

        assertThat(found.filter { it.rule == "production-logic-in-test" }.map { it.path to it.line })
            .containsExactly("tests/helpers/common.bash" to 2)
    }

    @Test
    fun `names the functions of the module that the expected value runs and the path of the module`() {
        val test =
            """
            @test "the VM names a report without services" {
                [ "$(jq -r .text out.json)" = "$(jq -nr -L lib 'include "mac-report"; missing, SCHEMA')" ]
            }
            """.trimIndent()
        val files = production + ("tests/mac-agent.bats" to test)

        val found = RepositoryScan(root).scan(files, listOf("tests/mac-agent.bats")).candidates.single()

        assertThat(found.rule).isEqualTo("production-logic-in-test")
        assertThat(found.message).contains("missing", "SCHEMA", "lib/mac-report.jq")
    }

    @Test
    fun `does not take an actual value, another module, or an unknown function of a module as an expected value`() {
        val test =
            $$"""
            @test "the VM accepts the report of the agent unchanged" {
                [ "$(jq -c -L lib 'include "mac-report"; report' <<<"$REPORT")" = "$(jq -c . <<<"$REPORT")" ]
                [ "$(jq -cS -L "$SOURCE_DIR/lib" 'include "mac-report"; report | .commands' stdin)" = \
                    "$(jq -cS .commands stdin)" ]
                [ "$output" = "$(jq -c -L lib 'include "mac-report"; versions' in.json)" ]
                [ "$output" = "$(jq -c -L lib 'include "other"; report' in.json)" ]
                [ "$output" = "$(jq -c -L tests 'include "mac-report"; report' in.json)" ]
                [ "$output" = "$(jq -c -L lib 'import "mac-report" as m; report' in.json)" ]
                [ "$output" = "$(jq -c -L lib -f lib/mac-report.jq in.json)" ]
                run jq -c -L lib 'include "mac-report"; report' in.json
                cmp out.json <(jq -c -L lib 'include "mac-report"; report' in.json)
                [ -n "$(jq -c -L lib 'include "mac-report"; report' in.json)" ]
            }
            """.trimIndent()

        assertThat(candidates("production-logic-in-test", test)).isEmpty()
    }

    @Test
    fun `finds a module of a directory with its name and without -L, and none among the fixtures of the tests`() {
        val files =
            mapOf(
                "lib/versions/versions.jq" to "def cycles: .cycles;\n",
                "share/feeds.jq" to "def feed: .feed;\n",
                "tests/fixtures/fake.jq" to "def fake: .fake;\n"
            )
        val test =
            $$"""
            @test "the module reads the feeds" {
                [ "$output" = "$(jq -L lib 'include "versions"; cycles' in.json)" ]
                [ "$output" = "$(jq 'include "feeds"; feed' in.json)" ]
                [ "$output" = "$(jq -L tests/fixtures 'include "fake"; fake' in.json)" ]
            }
            """.trimIndent()

        assertThat(candidates("production-logic-in-test", test, files)).containsExactly(2, 3)
        assertThat(candidates("production-logic-in-test", test, emptyMap())).isEmpty()
    }
}

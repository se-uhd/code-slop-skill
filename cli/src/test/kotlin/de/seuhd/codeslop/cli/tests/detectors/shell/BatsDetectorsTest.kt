package de.seuhd.codeslop.cli.tests.detectors.shell

import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.detectors.Detection
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.nio.file.Path

class BatsDetectorsTest {
    @TempDir
    lateinit var root: Path

    private fun lines(
        detector: Detector,
        text: String
    ) = Detection(root).lines(detector, "deploy.bats", text)

    @Test
    fun `finds a check before && that another check follows, and not a check that guards a command`() {
        val text =
            """
            setup() {
                [ -f config ] && echo found
            }
            @test "deploy refuses an unsigned tag" {
                run deploy v1.0.0
                [ -f refused ] && grep -q refused log
                [[ -f a && -f b ]]
                test -f out && echo ok
                grep -q a log && true
                (( count > 0 )) && echo yes
                echo done && true
                [ -f last ] && echo last
            }
            @test "the last check" {
                [ -f only ] && echo only

            }
            """.trimIndent()

        assertThat(lines(BatsCheckBeforeAnd(), text)).containsExactly(6)
    }

    @Test
    fun `finds a check of a list over lines before a later command, and not one that ends the test with its list`() {
        val later =
            $$"@test \"checks over lines\" {\n    run deploy\n    [ \"$status\" -eq 0 ] && [ \"$output\" = x ] &&\n" +
                "        echo checked\n    echo after\n}\n"
        val last =
            $$"@test \"checks at the end\" {\n    run deploy\n    [ \"$status\" -eq 0 ] && [ \"$output\" = x ] &&\n" +
                "        echo checked\n}\n"

        assertThat(lines(BatsCheckBeforeAnd(), later)).containsExactly(3)
        assertThat(lines(BatsCheckBeforeAnd(), last)).isEmpty()
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            $$"[ \"$status\" -eq 0 ] && [ \"$output\" = x ]; echo done | 3",
            $$"[ \"$status\" -eq 0 ] && [ \"$output\" = x ]\\n    echo done | 3",
            $$"[ \"$status\" -eq 0 ] && [ \"$output\" = x ] | ",
            $$"if true; then\\n    [ \"$status\" -eq 0 ] && [ \"$output\" = x ]\\n    fi | ",
            $$"if true; then\\n    ! [ \"$status\" -eq 1 ] && [ \"$output\" = x ]\\n    fi | ",
            $$"if true; then\\n    [ \"$status\" -eq 0 ] && [ \"$output\" = x ]; echo done\\n    fi | 4"
        ]
    )
    fun `finds a check before && by where its status goes, whatever the lines of the list`(
        body: String,
        line: Int?
    ) {
        val text = "@test \"checks\" {\n    run deploy\n    ${body.replace("\\n", "\n")}\n}\n"

        assertThat(lines(BatsCheckBeforeAnd(), text)).isEqualTo(listOfNotNull(line))
    }

    @Test
    fun `finds a check in a list that a closed subshell continues before a sibling command`() {
        val text =
            "@test \"checks in a subshell\" {\n    run deploy\n" +
                $$"    ( [ \"$status\" -eq 0 ] && (cd out && true); echo after )\n    echo done\n}\n"

        assertThat(lines(BatsCheckBeforeAnd(), text)).containsExactly(3)
    }

    @Test
    fun `skips the functions that a test defines`() {
        val text =
            $$"""
            @test "stubs curl" {
                curl() {
                    echo ${1} > out
                    [ -f stub ] && grep -q stub out
                }
                function wget {
                    run stub
                }
                run curl
                [ -f out ] && grep -q curl out
                assert_success
            }
            """.trimIndent()

        assertThat(lines(BatsCheckBeforeAnd(), text)).containsExactly(10)
        assertThat(lines(BatsUnreadRun(), text)).isEmpty()
    }

    @Test
    fun `skips a function of a test whose brace opens on the next line`() {
        val text =
            """
            @test "stubs curl" {
                curl()
                {
                    [ -f stub ] && grep -q stub out
                }
                run curl
                [ -f out ] && grep -q curl out
                assert_success
            }
            """.trimIndent()

        assertThat(lines(BatsCheckBeforeAnd(), text)).containsExactly(7)
    }

    @Test
    fun `counts the call of a function that reads the status as a read, and not of one that only prints`() {
        val text =
            """
            check_deploy() {
                assert_success
            }
            announce() {
                echo "deploying"
            }
            @test "reads the status in a function" {
                run deploy
                check_deploy
            }
            @test "only announces" {
                run deploy
                announce
            }
            """.trimIndent()

        assertThat(lines(BatsUnreadRun(), text)).containsExactly(12)
    }

    @Test
    fun `counts the call of a function of a loaded file that reads the output as a read, also through another one`() {
        val helper =
            $$"""
            output_has() {
                local text
                text=$(say "$@") || return 1
                [[ $output == *"$text"* ]] || return 1
            }
            has_both() { output_has "$1" && output_has "$2"; }
            show() {
                printf '%s\n' "$output"
            }
            """.trimIndent()
        val text =
            """
            setup() {
                load helper
            }
            @test "greets" {
                run greet
                output_has hello
            }
            @test "greets twice" {
                run greet
                has_both hello world
            }
            @test "only shows the output" {
                run greet
                show
            }
            """.trimIndent()

        val lines =
            Detection(root).lines(BatsUnreadRun(), "tests/greet.bats", text, mapOf("tests/helper.bash" to helper))

        assertThat(lines).containsExactly(13)
    }

    @Test
    fun `reads the status after a case whose branch ends on a line of its own`() {
        val text =
            $$"""
            @test "deploys on linux" {
                case "$OS" in
                    linux)
                        run deploy
                        ;;
                esac
                assert_success
            }
            """.trimIndent()

        assertThat(lines(BatsUnreadRun(), text)).isEmpty()
    }

    @Test
    fun `finds a run whose status and output the test never reads or only prints`() {
        val text =
            $$"""
            @test "backup writes a dump" {
                run backup
            }
            @test "reads the status" {
                run backup
                [ "$status" -eq 0 ]
            }
            @test "two runs" {
                run first
                run second
                assert_success
            }
            @test "negated run" {
                run ! backup
                run -1 backup
            }
            @test "reads the lines" {
                run backup
                echo "${lines[0]}"
            }
            """.trimIndent()

        assertThat(lines(BatsUnreadRun(), text)).containsExactly(2, 9, 18)
    }

    @Test
    fun `finds a fixed sleep only outside a loop`() {
        val text =
            """
            @test "the service starts" {
                sleep 1
                while ! ready; do
                    sleep 0.1
                done
            }
            """.trimIndent()

        assertThat(lines(BatsSleep(), text)).containsExactly(2)
    }

    @Test
    fun `finds a fixed sleep in a substitution over lines at the line of the sleep`() {
        val text =
            """
            @test "the service starts" {
                out=$(
                    start_server
                    sleep 2
                )
                now=$(
                    sleep 1
                )
            }
            """.trimIndent()

        assertThat(lines(BatsSleep(), text)).containsExactly(4, 7)
    }

    @Test
    fun `counts the call of a function that reads the output behind do or then as a read`() {
        val text =
            $$"""
            output_has() {
                [[ $output == *"$1"* ]]
            }
            @test "reads in a loop" {
                run deploy
                for name in alpha beta; do output_has "$name"; done
            }
            @test "reads in a branch" {
                run deploy
                if true; then output_has alpha; fi
            }
            """.trimIndent()

        assertThat(lines(BatsUnreadRun(), text)).isEmpty()
    }
}

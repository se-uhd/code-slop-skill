package de.seuhd.codeslop.cli.tests.detectors.shell

import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.detectors.Detection
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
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
}

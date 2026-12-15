package de.seuhd.codeslop.cli.tests.detectors.shell

import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.detectors.Detection
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/** The forms that the second adversarial review of the Bats detectors found. */
class BatsFormsTest {
    @TempDir
    lateinit var root: Path

    private fun lines(
        detector: Detector,
        text: String
    ) = Detection(root).lines(detector, "deploy.bats", text)

    @Test
    fun `finds a sleep by its path, through a wrapper, and in a substitution`() {
        val text =
            """
            @test "waits" {
                /bin/sleep 1
                /usr/bin/sleep 1
                command sleep 1
                env LC_ALL=C sleep 1
                : "$(sleep 1)"
                x=`sleep 2`
                echo "sleep 1"
                sleeper 1
                sleep
                run sleep 1
                ! sleep 1
                echo '$(sleep 1)'
                ( sleep 1 )
            }
            """.trimIndent()

        assertThat(lines(BatsSleep(), text)).containsExactly(2, 3, 4, 5, 6, 7, 12, 14)
    }

    @Test
    fun `reads a command substitution in a double-quoted string as code`() {
        val text =
            $$"""
            @test "stamps" {
                printf '%s\n' "$(date +%s)" > stamp
                echo '$(date)'
                echo "at \$(date)"
                echo "${x:-$(date)}"
            }
            """.trimIndent()

        assertThat(lines(BatsClock(), text)).containsExactly(2, 5)
    }

    @Test
    fun `reads each substitution of a command from its start, so that an escape or a closing backquote opens none`() {
        val text =
            $$"""
            @test "stamps" {
                run echo "C:\\$(date +%Y)"
                run echo C:\\$(date +%Y)
                run echo "C:\\`date +%Y`"
                run echo "C:\$(date +%Y)"
                run cat `dirname "$BATS_TEST_FILENAME"`/fixtures/date
                now=$(
                    date +%s
                )
            }
            """.trimIndent()

        assertThat(lines(BatsClock(), text)).containsExactly(2, 3, 4, 8)
    }

    @Test
    fun `reads a command substitution in the body of a heredoc without a quoted delimiter as code`() {
        val text =
            """
            @test "stamps" {
                cat > a <<EOF
            at $(date +%s)
            EOF
                cat > b <<'EOF'
            at $(date +%s)
            EOF
                cat > c <<-EOF
            	at `sleep 1` and $(date)
            	EOF
                cat > d <<EOF
            sleep 1 and \$(date)
            EOF
            }
            """.trimIndent()

        assertThat(lines(BatsClock(), text)).containsExactly(3, 9)
        assertThat(lines(BatsSleep(), text)).containsExactly(9)
    }

    @Test
    fun `reports a sleep in the background as a candidate and not as an error`() {
        val text =
            """
            @test "frees a lock" {
                (
                    sleep 0.5
                    flock --unlock 9
                ) &
                { sleep 1; touch ready; } &
                sleep 1 &
                ( sleep 1; touch ready ) &> log
                ( sleep 1 ) && touch ready
                sleep 1
                sleep 1 &> log
            }
            """.trimIndent()

        assertThat(lines(BatsSleep(), text)).containsExactly(8, 9, 10, 11)
        assertThat(lines(BatsDelayedAction(), text)).containsExactly(3, 6, 7)
    }

    @Test
    fun `finds a check that compares a value with itself`() {
        val text =
            $$"""
            @test "compares" {
                run deploy
                [ "$output" = "$output" ]
                [ "$status" -eq "${status}" ]
                test "$output" == "$output"
                [[ $status -ge $status ]]
                [[ $output == "$output" ]]
                [[ $output == $output ]]
                assert_equal "$status" "$status"
                [ "$output" != "$output" ]
                ! [ "$output" = "$output" ]
                [ "$output" = "done" ]
                assert_equal "$output" "done"
                [ "$output" = "$output" -a -n x ]
                [ 1 -le 1 ]
            }
            """.trimIndent()

        assertThat(lines(BatsSelfComparison(), text)).containsExactly(3, 4, 5, 6, 7, 9, 15)
    }

    @Test
    fun `reads the run of a test on one line and a check on the line of the run`() {
        val text =
            $$"""
            @test "one line" { run deploy; }
            @test "one line that reads" { run deploy; [ "$status" -eq 0 ]; }
            @test "same line" {
                run deploy; assert_success
                cd dir && run deploy
            }
            @test "two on one line" { run first; run second; assert_success; }
            """.trimIndent()

        assertThat(lines(BatsUnreadRun(), text)).containsExactly(1, 5, 7)
    }

    @Test
    fun `ends an indented test at its closing brace`() {
        val text =
            $$"""
              @test "indented" {
                run deploy
              }
            @test "next" {
              run deploy
              [ "$status" -eq 0 ]
            }
            """.trimIndent()

        assertThat(lines(BatsUnreadRun(), text)).containsExactly(2)
    }
}

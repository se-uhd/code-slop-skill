package de.seuhd.codeslop.cli.tests.detectors.shell

import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.detectors.Detection
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/** The forms of command status, checks, and clock reads that the review of a Bats repository found. */
class BatsChecksTest {
    @TempDir
    lateinit var root: Path

    private fun lines(
        detector: Detector,
        text: String,
        production: Map<String, String> = emptyMap()
    ) = Detection(root).lines(detector, "tests/deploy.bats", text.trimIndent(), production)

    @Test
    fun `finds a negated command that does not end its test or its function`() {
        val text =
            $$"""
            @test "the log has no error" {
                run deploy
                ! grep -q error <<<"$output"
                run ! grep -q warning <<<"$output"
                if ! grep -q info log; then
                    ! [ -e lock ]
                fi
            }

            check_log() {
                ! grep -q error log
                echo checked
            }

            last() {
                ! grep -q error log
            }
            @test "inline" { ! grep -q error log; echo done; }

            quiet() {
                ! grep -q error log &>/dev/null
            }
            """

        assertThat(lines(BatsIgnoredNegation(), text)).containsExactly(3, 11, 18)
    }

    @Test
    fun `does not take a negated command with or false as ignored, the form that its message suggests`() {
        val text =
            $$"""
            @test "the log has no error" {
                run deploy
                ! grep -q error <<<"$output" || false
                ! grep -q warning <<<"$output" || false || true
                ! grep -q notice <<<"$output" ||
                    false
                [ "$status" -eq 0 ]
            }
            """

        assertThat(lines(BatsIgnoredNegation(), text)).containsExactly(4)
    }

    @Test
    fun `finds a declaration whose value runs a command`() {
        val text =
            """
            @test "the certificate is new" {
                local end=$(($(date '+%s') + 89 * 86400))
                export LOG="$(render)"
                readonly CERT=`openssl x509 -in cert.pem`
                local sum=$((1 + 2))
                local message=$'Line with `code`'
                local plain
                plain=$(render)
                echo local x=$(render)
                declare -r OUT=$(render) other=1
            }
            """

        assertThat(lines(BatsMaskedStatus(), text)).containsExactly(2, 3, 4, 10)
    }

    @Test
    fun `finds a check whose failure an or-list with true swallows in a test`() {
        val text =
            $$"""
            @test "the dump is kept" {
                [ -s dump.sql ] || true
                [[ -n $out ]] || :
                ((count > 0)) || return 0
                grep -q done log || true
                grep -qx done log || true
                grep --quiet done log || true
                assert_output done || true
                grep done log || true
                kill "$pid" || true
                [ -s dump.sql ] || return 1
                test -e lock || false
                command grep -q done log || true
                env LC_ALL=C grep -q done log || true
                command [ -s dump.sql ] || command true
            }

            cleanup() {
                [ -e lock ] || return 0
            }
            """

        assertThat(lines(BatsSwallowedCheck(), text)).containsExactly(2, 3, 4, 5, 6, 7, 8, 13, 14, 15)
    }

    @Test
    fun `finds run ! grep anywhere and ! grep as the last command`() {
        val text =
            $$"""
            @test "the keys file has no keys" {
                run install
                run ! grep -q '^[^#]' keys
                run -1 grep -q '^[^#]' keys
                run ! cmp a b
                ! grep -q key keys
                [ "$status" -eq 0 ]
            }

            @test "the log has no error" {
                run deploy
                ! grep -q error <<<"$output"
            }

            @test "the log has no warning" {
                run deploy
                ! env LC_ALL=C grep -q warning <<<"$output"
            }

            @test "the log has no notice" {
                run deploy
                ! command grep -q notice <<<"$output"
            }
            """

        assertThat(lines(BatsNegatedGrep(), text)).containsExactly(3, 12, 17, 22)
    }

    @Test
    fun `finds a check that reads SECONDS and leaves out a name that ends with it`() {
        val text =
            $$"""
            @test "the check ends in time" {
                SECONDS=0
                check_nas
                ((SECONDS < 10))
                [ "$SECONDS" -lt 10 ]
                [[ ${SECONDS} -lt 10 ]]
                [ "$LOCK_WAIT_SECONDS" -eq 5 ]
                echo "$SECONDS"
                until ((SECONDS > 30)); do sleep 1; done
                while [ "$SECONDS" -lt 30 ]; do
                    [ -f ready ] && break
                    sleep 1
                done
                while true; do
                    if ((SECONDS > 30)); then break; fi
                    sleep 1
                done
                if [ "$SECONDS" -gt 10 ]; then false; fi
            }
            """

        assertThat(lines(BatsElapsedSeconds(), text)).containsExactly(4, 5, 6, 18)
    }

    @Test
    fun `finds a check that a log text of the production code is absent`() {
        val text =
            $$"""
            @test "a failed import keeps the old certificate" {
                run install_cert new.crt
                [[ $output != *"the import stopped or restarted"* ]]
                [[ $output != *"E: "* ]]
                [[ $output != *"a text that the code never logs"* ]]
                [[ $output == *"the import stopped or restarted"* ]]
                [[ $version != *"the import stopped or restarted"* ]]
                [[ ${lines[0]} != *"ERROR: the import stopped"* ]]
                [[ $output != *"the import stopped"* ]]
                [[ $output != *"import stopped"* ]]
            }
            """
        val production = mapOf("lib/import.sh" to $$"log \"ERROR: the import stopped or restarted $unit\"\n")

        assertThat(lines(BatsAbsentLogLine(), text, production)).containsExactly(3, 8, 9)
    }

    @Test
    fun `finds an argument read by its position from the end in code and in a double-quoted string`() {
        val text =
            $$"""
            fetch() {
                out=${@: -2:1}
                cp release.tar.gz "${@: -2:1}"
                echo '${@: -1}'
                # target=${*: -1}
                echo "at $(pwd) ${*: -1}"
                cat >stub <<'EOF'
            target=${*: -1}
            EOF
            }
            """

        assertThat(lines(BatsPositionalArguments(), text)).containsExactly(2, 3, 6)
    }

    @Test
    fun `finds a sleep that flock runs with its lock`() {
        val text =
            $$"""
            @test "the renewal waits for the lock" {
                flock "$ACME_DIR/lock" sleep 2 &
                flock -w 5 --exclusive lock sleep 1 &
                flock -n 9 || exit 1
                flock lock sleep 1
            }
            """

        assertThat(lines(BatsDelayedAction(), text)).containsExactly(2, 3)
        assertThat(lines(BatsSleep(), text)).containsExactly(5)
    }
}

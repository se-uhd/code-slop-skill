package de.seuhd.codeslop.cli.tests.detectors.shell

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.detectors.Detection
import de.seuhd.codeslop.cli.tests.detectors.RepositoryScan
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.nio.file.Path

/** The Bats detectors on the syntax tree of shfmt, each with the forms that it reports and the forms that it leaves. */
class BatsDetectorsTest {
    @TempDir
    lateinit var root: Path

    private fun lines(
        detector: Detector,
        text: String,
        config: Config = Config.EMPTY
    ) = Detection(root, config).lines(detector, "tests/deploy.bats", text)

    @Test
    fun `finds a check before && that does not give the status of the body, and not a guard of a command`() {
        val text =
            $$"""
            setup() {
                [ -f config ] && [ -f other ]
                echo set
            }
            @test "deploy refuses an unsigned tag" {
                run deploy v1.0.0
                [ "$status" -eq 1 ] && grep -q refused <<<"$output"
                [ -f lock ] && rm lock
                if [ "$status" -eq 1 ] && [ -f x ]; then :; fi
                x=$([ -f a ] && [ -f b ])
                ! [ -f a ] && [ -f b ]
                [ "$output" = x ] && [ -f y ] || false
                [ "$status" -eq 0 ] && [ "$output" = x ]
            }
            """.trimIndent()

        assertThat(lines(BatsCheckBeforeAnd(), text)).containsExactly(2, 7)
    }

    @Test
    fun `takes a list at the end of a branch at the end of the test as the status of the test`() {
        val text =
            $$"@test \"t\" {\n    run a\n    if true; then\n        [ \"$status\" -eq 0 ] && [ -f x ]\n    fi\n}\n"

        assertThat(lines(BatsCheckBeforeAnd(), text)).isEmpty()
    }

    @ParameterizedTest(name = "bash = {0}")
    @CsvSource("'', ''", "3.2, 3", "4.0.44, 3", "4.1, ''", "5.2.21, ''")
    fun `finds a conditional in the middle of a test only below Bash 4_1`(
        bash: String,
        line: String
    ) {
        val text =
            $$"@test \"t\" {\n    run a\n    [[ $output == *done* ]]\n    [[ $output != *E:* ]] || false\n" +
                "    echo ok\n}\n"
        val config = Config(Toml.parse(if (bash.isEmpty()) "" else "[tests.bats]\nbash = \"$bash\"\n"))

        assertThat(lines(BatsCheckBeforeAnd(), text, config)).isEqualTo(listOfNotNull(line.toIntOrNull()))
    }

    @Test
    fun `finds a run whose result the test never reads or only prints, and not a run that a check or a helper reads`() {
        val text =
            $$"""
            output_has() { [[ $output == *"$1"* ]]; }
            @test "unread" {
                run backup
                echo "$output"
                run backup
                [ "$status" -eq 0 ]
            }
            @test "piped and read by a helper" {
                run backup
                echo "$output" | grep -q dump
                run backup
                output_has dump
                run -1 backup
                run ! backup
                run backup
                assert_success
            }
            """.trimIndent()

        assertThat(lines(BatsUnreadRun(), text)).containsExactly(3)
    }

    @Test
    fun `takes a read of the result of run without a dollar, in arithmetic, or after other options of run as a read`() {
        val text =
            $$"""
            status_ok() { (( status == 0 )); }
            @test "reads" {
                run app
                [ "${#lines[@]}" -eq 2 ]
                run app
                (( status == 0 ))
                run app
                [ $((status)) -eq 0 ]
                run app
                status_ok
                run app
                grep -q done <<<"$output"
                run --separate-stderr -0 app
                run --keep-empty-lines ! app
            }
            """.trimIndent()

        assertThat(lines(BatsUnreadRun(), text)).isEmpty()
    }

    @Test
    fun `finds each check before && whose failure the list loses`() {
        val text =
            $$"@test \"t\" {\n    run a\n    [ \"$status\" -eq 0 ] &&\n        [ \"$output\" = x ] &&\n" +
                "        echo done\n    echo after\n}\n"

        assertThat(lines(BatsCheckBeforeAnd(), text)).containsExactly(3, 4)
    }

    @Test
    fun `finds a negation that ShellCheck does not report, in a branch, before &&, or in a function of a Bats file`() {
        val text =
            """
            check() {
                ! grep -q a log
                echo
            }
            @test "t" {
                case q in
                    q) ! grep -q b log ;;
                esac
                if true; then
                    ! grep -q c log
                fi
                { ! grep -q d log; }
                ! grep -q e log && echo
                ! grep -q f log
                ! grep -q g log || false
                if ! grep -q h log; then :; fi
                x=$(! grep -q i log)
                echo
            }
            @test "last" {
                if true; then
                    ! grep -q j log
                fi
            }
            """.trimIndent()

        val function = "check() {\n    ! grep -q a log\n    echo\n}\n"

        assertThat(lines(BatsIgnoredNegation(), text)).containsExactly(2, 7, 10, 12, 13)
        assertThat(lines(BatsIgnoredNegation(), function)).containsExactly(2)
        assertThat(Detection(root).lines(BatsIgnoredNegation(), "tests/helper.bash", function)).isEmpty()
    }

    @Test
    fun `finds a declaration whose value hides a command substitution that ShellCheck does not report`() {
        val text =
            $$"""
            @test "t" {
                local end=$(($(date +%s) + 60))
                local name=${NAME:-$(hostname)}
                local all=( $(ls) )
                local out=$(render)
                local text="at $(date)"
                local twice=$(echo $(render))
                local plain=1
                echo
            }
            top=$(( $(date +%s) + 1 ))
            """.trimIndent()

        assertThat(lines(BatsMaskedStatus(), text)).containsExactly(2, 3, 4)
    }

    @Test
    fun `finds the three forms that neither ShellCheck nor the other detectors report`() {
        val text =
            $$"""
            #!/usr/bin/env bats

            @test "negation in a case branch" {
              run echo "error: disk full"
              case quiet in
                quiet) ! grep -q error <<<"$output" ;;
              esac
              [ "$status" -eq 0 ]
            }

            @test "negation in an if branch" {
              run echo "error: disk full"
              if true; then
                ! grep -q error <<<"$output"
              fi
              [ "$status" -eq 0 ]
            }

            @test "declaration around an arithmetic substitution" {
              local end=$(($(false) + 89 * 86400))
              echo "$end"
            }
            """.trimIndent()

        assertThat(RepositoryScan(root).errors("neverfail-test", "test/gap.bats", text)).containsExactly(6, 14, 20)
    }

    @Test
    fun `finds a skip without a reason`() {
        assertThat(lines(BatsSkipWithoutReason(), "@test \"t\" {\n    skip\n    skip ''\n    skip \"slow\"\n}\n"))
            .containsExactly(2, 3)
    }

    @Test
    fun `finds a fixed sleep outside a polling loop and the background, and a sleep in the background as a warning`() {
        val text =
            """
            @test "t" {
                sleep 2
                x=$(sleep 1; echo)
                until [ -f ready ]; do sleep 1; done
                ( sleep 1; release ) &
                /bin/sleep 3
                sleep
            }
            """.trimIndent()

        val scan = RepositoryScan(root)

        assertThat(scan.errors("fixed-wait", "tests/deploy.bats", text)).containsExactly(2, 3, 6)
        assertThat(scan.candidates("fixed-wait", "tests/deploy.bats", text)).containsExactly(5)
    }

    @Test
    fun `finds a check that compares a value with itself, and not a negated one or one with the expected value`() {
        val text =
            $$"""
            @test "t" {
                [ "$output" = "$output" ]
                [[ ${status} -eq $status ]]
                assert_equal "$output" "$output"
                ! [ "$output" = "$output" ]
                [ "$output" = "x" ]
                test "$status" -eq 0
            }
            """.trimIndent()

        assertThat(lines(BatsSelfComparison(), text)).containsExactly(2, 3, 4)
    }

    @Test
    fun `finds a date that reads the clock as the first command of a substitution`() {
        val text = "@test \"t\" {\n    now=$(date +%s)\n    fixed=$(date -d 2025-11-27T10:00:00Z +%s)\n    date\n}\n"

        assertThat(lines(BatsClock(), text)).containsExactly(2)
    }

    @Test
    fun `finds a check whose failure a command after an or swallows in a test, and not a cleanup or a guard`() {
        val text =
            $$"""
            guard() { [[ -n $1 ]] || return 0; }
            @test "t" {
                [ -s dump.sql ] || true
                grep -q done log && echo ok || :
                grep done log || true
                kill "$pid" || true
                [ -f a ] || fail "no a"
                assert_success || echo failed
            }
            """.trimIndent()

        assertThat(lines(BatsSwallowedCheck(), text)).containsExactly(3, 4, 8)
    }

    @Test
    fun `finds a negated grep that ends a test or a function, and not run ! grep or a negation before the end`() {
        val text =
            """
            @test "last" {
                ! grep -q a keys
            }
            @test "run" {
                run ! grep -q a keys
            }
            @test "middle" {
                ! grep -q a keys
                echo done
            }
            helper() { ! grep -q b keys; }
            """.trimIndent()

        assertThat(lines(BatsNegatedGrep(), text)).containsExactly(2, 11)
    }

    @Test
    fun `finds a check that reads SECONDS, and not a polling loop that SECONDS limits`() {
        val text =
            $$"""
            @test "t" {
                SECONDS=0
                ((SECONDS < 10))
                while ((SECONDS < 10)); do sleep 1; done
                echo "$SECONDS"
            }
            """.trimIndent()

        assertThat(lines(BatsElapsedSeconds(), text)).containsExactly(3)
    }

    @Test
    fun `finds the absence of a log text that the production code spells out`() {
        val text =
            $$"""
            @test "t" {
                run install_cert new.crt
                [[ $output != *"the import stopped or restarted"* ]]
                [[ $output != *"some other text here"* ]]
            }
            """.trimIndent()
        val production = mapOf("lib/import.sh" to $$"log \"ERROR: the import stopped or restarted $unit\"\n")

        val found = Detection(root).lines(BatsAbsentLogLine(), "tests/deploy.bats", text, production)

        assertThat(found).containsExactly(3)
    }

    @Test
    fun `finds an argument read by its position from the end in code and in double quotes, not in single quotes`() {
        val text = $$"curl() {\n    out=${@: -2:1}\n    cp a \"${@: -2:1}\"\n    echo '${@: -1}'\n}\n"

        assertThat(lines(BatsPositionalArguments(), text)).containsExactly(2, 3)
    }

    @Test
    fun `notes a stub script that shfmt cannot parse`() {
        val files =
            mapOf(
                "tests/a.bats" to "@test \"t\" {\n    [ -f a ]\n}\n",
                "tests/bin/curl" to "#!/bin/bash\nif true; then\n"
            )

        val notes = RepositoryScan(root).scan(files).notes

        assertThat(notes).anyMatch { it.startsWith("tests/bin/curl: [unread-shell-file]") }
    }

    @Test
    fun `notes a shell file that shfmt cannot parse, and reports no finding and no unused suppression comment in it`() {
        val text =
            $$"""
            BATS_TEST_RETRIES=2
            curl() {
                out=${@: -2:1}
            }
            @test "t" {
                # code-slop: allow fixed-wait the lock expires after a second
                sleep 2
                echo "OUTPUT
            }
            """.trimIndent()

        val unread = RepositoryScan(root).scan(mapOf("tests/a.bats" to text))
        val parsed = RepositoryScan(root).scan(mapOf("tests/a.bats" to text.replace("OUTPUT", "\"")))

        assertThat(unread.notes).anyMatch { it.startsWith("tests/a.bats: [unread-shell-file]") }
        assertThat(unread.errors + unread.candidates).isEmpty()
        assertThat((parsed.errors + parsed.candidates).map { it.line to it.rule })
            .containsExactlyInAnyOrder(1 to "flaky-test", 3 to "fragile-test")
    }
}

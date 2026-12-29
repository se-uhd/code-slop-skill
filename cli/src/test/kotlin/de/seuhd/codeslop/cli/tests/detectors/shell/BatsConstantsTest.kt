package de.seuhd.codeslop.cli.tests.detectors.shell

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import de.seuhd.codeslop.cli.tests.detectors.RepositoryScan
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Path

/**
 * `production-logic-in-test` in Bats, where a test reads a limit constant of a production script that it
 * sources. On 2026-12-03, `tests/mac-agent.bats` of seuhd-infra read `CACHE_SECONDS` of `mac/agent.sh` this way.
 */
class BatsConstantsTest {
    @TempDir
    lateinit var root: Path

    private val agent =
        "#!/usr/bin/env bash\nSEND_SECONDS=60\nSCHEMA=2\nLOCK_SECONDS=75\nBREW_SECONDS=600\nCACHE_SECONDS=21600\n" +
            "RETRY_SECONDS=3600\nreadonly MAX_BYTES=\"300\" # the longest report\nNAME_SECONDS=$1\n" +
            "main() {\n    LOCAL_SECONDS=5\n}\n"

    private fun lines(
        test: String,
        files: Map<String, String> = mapOf("mac/agent.sh" to agent),
        config: Config = Config.EMPTY
    ): List<Int> = RepositoryScan(root, config, BOUNDARY).errors(RULE, "tests/mac-agent.bats", test, files)

    @Test
    fun `finds the constants of the script that a function of the test sources, as in seuhd-infra`() {
        val test =
            $$"""
            load_mac() {
                source "$SOURCE_DIR/mac/$1"
            }

            @test "the agent asks Homebrew again after CACHE_SECONDS" {
                load_mac agent.sh
                section brew $((1000 + CACHE_SECONDS - 1)) yes
                [ "$SECTION" = "{\"checked_at\":$((1000 + CACHE_SECONDS))}" ]
                section brew $((1000 + CACHE_SECONDS + 2 * RETRY_SECONDS)) yes
                [[ $(cat "$BATS_TEST_TMPDIR/run-as") == "$BREW_SECONDS 501 "* ]] || false
                [ "$(cat "$BATS_TEST_TMPDIR/seconds")" = "${SEND_SECONDS}" ]
                [[ $output == *"$(say timed_out "$RECEIVER" "$SEND_SECONDS")"* ]] || false
                (( ${#REPORT} <= MAX_BYTES ))
            }
            """.trimIndent()

        assertThat(lines(test)).containsExactly(7, 8, 9, 10, 11, 13)
    }

    @Test
    fun `reads a constant of a command in a group in a pipe as of a command in a pipe`() {
        val test =
            $$"@test \"t\" {\n  source \"$ROOT/mac/agent.sh\"\n  send \"$SEND_SECONDS\" | cat\n" +
                $$"  { send \"$LOCK_SECONDS\"; } | cat\n}"

        assertThat(lines(test)).containsExactly(3, 4)
    }

    @Test
    fun `reads a constant on the line after a backslash as on the line of its command`() {
        val run = "run agent \\\n    --limit"
        val head = $$"@test \"t\" {\n  source \"$ROOT/mac/agent.sh\"\n  $$run \"$SEND_SECONDS\"\n"
        val test = $$"$$head  echo \"$output\"\n  $$run \"$LOCK_SECONDS\"\n  [ \"$status\" -eq 0 ]\n}"

        assertThat(lines(test)).containsExactly(7)
    }

    @Test
    fun `takes a constant in the expected text of a check from a builder of the text, as at line 459 of seuhd-infra`() {
        val test =
            $$"""
            @test "the agent reports a timeout" {
                source "$ROOT/mac/agent.sh"
                [[ $output == *"$(say timed_out "$RECEIVER" "$SEND_SECONDS")"* ]] || false
                assert_equal "$(seconds)" "$(printf %s "$SEND_SECONDS")"
                [ "$(timeout_of "$SEND_SECONDS")" = 60 ]
                assert_equal "$(timeout_of "$SEND_SECONDS")" 60
                [ -n "$(timeout_of "$SEND_SECONDS")" ]
                grep -q "$(say timed_out "$SEND_SECONDS")" log
                cmp log <(head -n "$SEND_SECONDS" all)
            }
            """.trimIndent()

        assertThat(lines(test)).containsExactly(5, 6, 7, 9)
    }

    @Test
    fun `takes a constant of an action as a boundary value only when a check follows before the next read`() {
        val test =
            $$"""
            @test "the batch ends" {
                source "$ROOT/mac/agent.sh"
                advance_clock "$CACHE_SECONDS"
                send part
                advance_clock "$CACHE_SECONDS"
                send rest
            }

            @test "the cache expires" {
                source "$ROOT/mac/agent.sh"
                advance_clock "$CACHE_SECONDS"
                fresh brew
                [ "$status" -eq 1 ]
                head -c "$MAX_BYTES" /dev/zero | tr '\0' a >report
                advance_clock "$CACHE_SECONDS" >clock.log
                advance_clock "x$CACHE_SECONDS"
                advance_clock $CACHE_SECONDS
                section brew "$CACHE_SECONDS"
                cd cache && advance_clock "$CACHE_SECONDS"
                [ -d cache ] && advance_clock "$CACHE_SECONDS"
                fresh brew
                advance_clock "$RETRY_SECONDS"
                [ "$(age)" -lt "$RETRY_SECONDS" ]
                section brew $((1000 + $CACHE_SECONDS)) yes
            }
            """.trimIndent()

        assertThat(lines(test)).containsExactly(11, 14, 15, 16, 19, 22, 23, 24)
    }

    @Test
    fun `leaves out a name that the test sets, a word, a comment, single quotes, and a name of no limit`() {
        val test =
            $$"""
            @test "the lock ends after LOCK_SECONDS" {
                source "$REPO/mac/agent.sh"
                LOCK_SECONDS=1
                run lock $((LOCK_SECONDS + 1))
                (( CACHE_SECONDS = 5 ))
                echo CACHE_SECONDS '$CACHE_SECONDS' "$SCHEMA" "$NAME_SECONDS" "$LOCAL_SECONDS" # $CACHE_SECONDS
                [ "$status" -eq 0 ]
            }
            """.trimIndent()

        assertThat(lines(test)).isEmpty()
    }

    @ParameterizedTest
    @ValueSource(strings = ["helper", $$"\"$BATS_TEST_DIRNAME/helper\""])
    fun `reads the sources of a loaded helper and of the dot command`(load: String) {
        val helper = $$"load helper\nload_script() {\n    . \"$REPO_DIR/$1\"\n}\n"
        val test =
            $$"""
            setup() {
                load $$load
            }

            @test "mac-receive rejects a report that is a byte longer" {
                load_script libexec/mac-receive
                run receive "$(head -c $((MAX_BYTES + 1)) /dev/zero)"
            }
            """.trimIndent()
        val receive = "#!/usr/bin/env bash\nMAX_BYTES=1048576\n"

        assertThat(lines(test, mapOf("libexec/mac-receive" to receive, "tests/helper.bash" to helper)))
            .containsExactly(7)
    }

    @Test
    fun `reads a source of a loaded helper from the directory of the test that loads it`() {
        val helper = $$"source \"$BATS_TEST_DIRNAME/../lib/limits.sh\"\n"
        val test = "setup() {\n    load helpers/common\n}\n\n@test \"x\" {\n    run x $((MAX_BYTES + 1))\n}\n"
        val files =
            mapOf(
                "lib/limits.sh" to "#!/usr/bin/env bash\nMAX_BYTES=300\n",
                "tests/helpers/common.bash" to helper,
                "tests/lib/limits.sh" to "#!/usr/bin/env bash\nOTHER=1\n"
            )

        assertThat(lines(test, files)).containsExactly(6)
    }

    @Test
    fun `reads a source in a helper of a subfolder from the directory of the test, also in the scan of the helper`() {
        val helper =
            $$"source \"$BATS_TEST_DIRNAME/../lib/cache.sh\"\n\nrun_after_cache() {\n" +
                "    run fresh brew $((1000 + CACHE_SECONDS))\n}\n"
        val test = "setup() {\n    load helpers/common\n}\n\n@test \"x\" {\n    run_after_cache\n}\n"
        val files =
            mapOf(
                "lib/cache.sh" to "#!/usr/bin/env bash\nCACHE_SECONDS=21600\n",
                "tests/helpers/common.bash" to helper,
                "tests/mac-agent.bats" to test
            )

        val errors =
            RepositoryScan(root, detectors = BOUNDARY).scan(files, listOf("tests/mac-agent.bats")).errors.filter {
                it.rule ==
                    RULE
            }

        assertThat(errors.map { it.path to it.line }).containsExactly("tests/helpers/common.bash" to 4)
    }

    @Test
    fun `reads a source of a helper that a loaded helper loads from the directory of the test, scanning the helper`() {
        val common =
            "load asserts\n\nrun_after_cache() {\n" + "    run fresh brew $((1000 + CACHE_SECONDS))\n}\n"
        val test = "setup() {\n    load helpers/common\n}\n\n@test \"x\" {\n    run_after_cache\n}\n"
        val files =
            mapOf(
                "lib/cache.sh" to "#!/usr/bin/env bash\nCACHE_SECONDS=21600\n",
                "tests/helpers/common.bash" to common,
                "tests/asserts.bash" to $$"source \"$BATS_TEST_DIRNAME/../lib/cache.sh\"\n",
                "tests/mac-agent.bats" to test
            )

        val errors =
            RepositoryScan(root, detectors = BOUNDARY).scan(files, listOf("tests/mac-agent.bats")).errors.filter {
                it.rule ==
                    RULE
            }

        assertThat(errors.map { it.path to it.line }).containsExactly("tests/helpers/common.bash" to 4)
    }

    @Test
    fun `needs a source that matches the script of the constant`() {
        val other = $$"@test \"x\" {\n    source \"$ROOT/lib/common.sh\"\n    run x $((CACHE_SECONDS + 1))\n}\n"
        val none = "@test \"x\" {\n    load missing\n    run x $((CACHE_SECONDS + 1))\n}\n"
        val files = mapOf("mac/agent.sh" to agent, "lib/common.sh" to "DAYS=7\n")

        assertThat(lines(other, files)).isEmpty()
        assertThat(lines(none, files)).isEmpty()
    }

    @Test
    fun `takes any script for a source whose path is an expansion, and the prefixes of the configuration`() {
        val test =
            $$"@test \"x\" {\n    source \"$1\"\n    run x \"$MM_BACKUP_KEEP\" \"$GITLAB_KEEP\"\n" +
                $$"    [ \"$status\" -eq 0 ]\n}\n"
        val config =
            Config(
                Toml.parse("[rules.neverfail-test]\nprefixes = [\"MM_\"]\n")
            )
        val common = "MM_BACKUP_KEEP=7\nGITLAB_KEEP=2\n"

        assertThat(lines(test, mapOf("lib/common.sh" to common), config)).containsExactly(3)
    }

    @Test
    fun `reads a constant at the top of the file, in a substitution of an action, and before its own assignment`() {
        val heredoc = "cat <<EOF\nHEREDOC_SECONDS=5\nEOF\n"
        val test =
            $$"""
            source "$ROOT/mac/$1"
            LIMIT=$((MAX_BYTES + 1))
            advance_clock "$CACHE_SECONDS"

            @test "the cache expires" {
                section brew "$(printf %s "$CACHE_SECONDS")" yes
                CACHE_SECONDS=$((CACHE_SECONDS + 1))
                section brew $((1000 + CACHE_SECONDS)) yes
                run x $((HEREDOC_SECONDS + 1))
                [ "$status" -eq 0 ]
            }
            """.trimIndent()

        assertThat(lines(test, mapOf("mac/agent.sh" to agent, "mac/heredoc.sh" to heredoc))).containsExactly(2, 6, 7)
    }

    @Test
    fun `names the constant and its script in the message`() {
        val test =
            $$"@test \"x\" {\n    source \"$ROOT/mac/agent.sh\"\n    run x $((CACHE_SECONDS + RETRY_SECONDS))\n}\n"
        val files = mapOf("mac/agent.sh" to agent, "tests/a.bats" to test)

        val errors =
            RepositoryScan(root, detectors = BOUNDARY).scan(files, listOf("tests/a.bats")).errors.filter {
                it.rule ==
                    RULE
            }

        assertThat(errors.map { it.line }).containsExactly(3)
        assertThat(errors.single().message).contains("CACHE_SECONDS", "RETRY_SECONDS", "mac/agent.sh")
    }

    private companion object {
        const val RULE = "production-logic-in-test"
        val BOUNDARY = listOf(BatsBoundaryConstant())
    }
}

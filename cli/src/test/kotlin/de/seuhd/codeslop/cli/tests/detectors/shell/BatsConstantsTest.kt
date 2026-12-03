package de.seuhd.codeslop.cli.tests.detectors.shell

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import de.seuhd.codeslop.cli.tests.detectors.RepositoryScan
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/**
 * `boundary-from-production-constant` of Bats: a test reads a constant of a limit of a production script that it
 * sources, as `tests/mac-agent.bats` of seuhd-infra read `CACHE_SECONDS` of `mac/agent.sh` on 2026-12-03.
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
    ): List<Int> = RepositoryScan(root, config).errors(RULE, "tests/mac-agent.bats", test, files)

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

        assertThat(lines(test)).containsExactly(7, 8, 9, 10, 11, 12, 13)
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

    @Test
    fun `reads the sources of a loaded helper and of the dot command`() {
        val helper = $$"load_script() {\n    . \"$REPO_DIR/$1\"\n}\n"
        val test =
            $$"""
            setup() {
                load helper
                load "$BATS_TEST_DIRNAME/helper"
            }

            @test "mac-receive rejects a report that is a byte longer" {
                load_script libexec/mac-receive
                run receive "$(head -c $((MAX_BYTES + 1)) /dev/zero)"
            }
            """.trimIndent()
        val receive = "#!/usr/bin/env bash\nMAX_BYTES=1048576\n"

        assertThat(lines(test, mapOf("libexec/mac-receive" to receive, "tests/helper.bash" to helper)))
            .containsExactly(8)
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
        val test = $$"@test \"x\" {\n    source \"$1\"\n    run x \"$MM_BACKUP_KEEP\" \"$GITLAB_KEEP\"\n}\n"
        val config =
            Config(
                Toml.parse("[tests.rules.boundary-from-production-constant]\nprefixes = [\"MM_\"]\n")
            )
        val common = "MM_BACKUP_KEEP=7\nGITLAB_KEEP=2\n"

        assertThat(lines(test, mapOf("lib/common.sh" to common), config)).containsExactly(3)
    }

    private companion object {
        const val RULE = "boundary-from-production-constant"
    }
}

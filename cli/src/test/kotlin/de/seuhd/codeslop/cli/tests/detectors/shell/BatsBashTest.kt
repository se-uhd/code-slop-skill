package de.seuhd.codeslop.cli.tests.detectors.shell

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.tests.Scanner
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.nio.file.Path

/**
 * `ignored-check-status` flags a `[[ ]]` in the middle of a Bats test only for the Bash before 4.1 that
 * `[tests.bats] bash` or a glob of `[tests.bats.bash-files]` names.
 */
class BatsBashTest {
    @TempDir
    lateinit var work: Path

    @ParameterizedTest(name = "bash = {0}")
    @CsvSource("'', ''", "3.2, 4", "4.0.44, 4", "4.1, ''", "5.2.21, ''")
    fun `flags a conditional in the middle of a test only below Bash 4_1`(
        bash: String,
        line: String
    ) {
        val repository = Repository(work)
        val path = "tests/a.bats"
        repository.write(
            path,
            $$"@test \"works\" {\n    run deploy\n    [ \"$status\" -eq 0 ]\n" +
                $$"    [[ $output == *done* ]]\n    [[ $output != *E:* ]] || false\n    echo ok\n}\n"
        )
        val toml = if (bash.isEmpty()) "" else "[tests.bats]\nbash = \"$bash\"\n"

        val result = Scanner(repository.root, Config(Toml.parse(toml))).scan(listOf(path))

        assertThat(result.errors.filter { it.rule == "ignored-check-status" }.map { it.line })
            .isEqualTo(listOfNotNull(line.toIntOrNull()))
    }

    @Test
    fun `a conditional that ends a clause of a case statement at the end of a body is its last command`() {
        val repository = Repository(work)
        val path = "tests/mac-agent.bats"
        repository.write(
            path,
            $$"launchctl() {\n    printf 'launchctl %s\\n' \"$*\" >>\"$CALLS\"\n    case $1 in\n" +
                $$"        print) [[ -e $BATS_TEST_TMPDIR/loaded ]] ;;\n        bootstrap) : >loaded ;;\n" +
                $$"        bootout)\n            [[ -z ${KEEPS_LOADED-} ]] || return 36\n            rm -f loaded\n" +
                "            ;;\n    esac\n}\n" +
                $$"@test \"works\" {\n    case $MODE in\n        a) [[ $output == *done* ]] ;;\n    esac\n" +
                "    echo ok\n}\n" +
                $$"@test \"nested\" {\n    run deploy\n    case $a in\n        x) case $b in\n" +
                "                y) (( status == 0 )) ;&\n            esac ;;\n        z) : ;;\n    esac\n}\n"
        )

        val result = Scanner(repository.root, Config(Toml.parse("[tests.bats]\nbash = \"3.2\"\n"))).scan(listOf(path))

        assertThat(result.errors.filter { it.rule == "ignored-check-status" }.map { it.line }).containsExactly(14)
    }

    @Test
    fun `takes the Bash of the first glob that matches a file, or else the Bash of all files`() {
        val repository = Repository(work)
        val text = $$"@test \"works\" {\n    run deploy\n    [[ $output == *done* ]]\n    echo ok\n}\n"
        val paths = listOf("tests/mac-agent.bats", "tests/linux.bats", "tests/mac-check.bats")
        paths.forEach { repository.write(it, text) }
        val toml =
            "[tests.bats]\nbash = \"5.2\"\n[tests.bats.bash-files]\n\"tests/mac-check.bats\" = \"5.2\"\n" +
                "\"tests/mac-*.bats\" = \"3.2\"\n"

        val result = Scanner(repository.root, Config(Toml.parse(toml))).scan(paths)

        assertThat(result.errors.filter { it.rule == "ignored-check-status" }.map { "${it.path}:${it.line}" })
            .containsExactly("tests/mac-agent.bats:3")
    }
}

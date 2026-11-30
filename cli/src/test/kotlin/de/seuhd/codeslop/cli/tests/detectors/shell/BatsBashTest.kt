package de.seuhd.codeslop.cli.tests.detectors.shell

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.tests.Scanner
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.nio.file.Path

/**
 * `ignored-check-status` flags a `[[ ]]` in the middle of a Bats test only for the Bash before 4.1 that
 * `[tests.bats] bash` names.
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
}

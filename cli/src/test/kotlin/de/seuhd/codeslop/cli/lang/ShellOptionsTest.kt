package de.seuhd.codeslop.cli.lang

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

/** The shell options before a script, which the push guard and `vendor --check` read the same way. */
class ShellOptionsTest {
    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            "script a | 0 | false | false",
            "-e script a | 1 | false | false",
            "-xo errexit script a | 2 | false | false",
            "-eO extglob script a | 2 | false | false",
            "+o posix script a | 2 | false | false",
            "--rcfile rc script a | 2 | false | false",
            "--init-file rc script a | 2 | false | false",
            "--norc -e script a | 2 | false | false",
            "-e -- script a | 2 | false | false",
            "- script a | 1 | false | false",
            "-c 'git push' name | 1 | true | false",
            "-ec 'git push' name | 1 | true | false",
            "-s script a | 1 | false | true",
            "-es script a | 1 | false | true"
        ]
    )
    fun `gives the word after the options, and whether the shell runs a string or its standard input`(
        line: String,
        operand: Int,
        string: Boolean,
        input: Boolean
    ) {
        val reading = ShellOptions.read(line.split(' '))

        assertThat(listOf(reading.operand, reading.string, reading.input)).containsExactly(operand, string, input)
    }

    @ParameterizedTest
    @CsvSource(
        "-n script, false",
        "-xn script, false",
        "-o noexec script, false",
        "-e script, true",
        "+o noexec script, true",
        "--norc script, true",
        "-x noexec, true"
    )
    fun `tells whether the shell runs commands, which -n and -o noexec turn off`(
        line: String,
        runs: Boolean
    ) {
        assertThat(ShellOptions.read(line.split(' ')).runs).isEqualTo(runs)
    }
}

package de.seuhd.codeslop.cli.lang

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource

/**
 * The command that a wrapper such as `env` or `timeout` runs, as `ShellHeads.unwrapped` reads it with the single
 * wrapper table of `lang`.
 */
class ShellWrappersTest {
    private fun unwrapped(line: String): List<String> = ShellHeads.unwrapped(line.split(' '))

    @ParameterizedTest
    @ValueSource(
        strings = [
            "env -u GIT_DIR x a",
            "env --unset=GIT_DIR -i - LC_ALL=C x a",
            "env -C dir -- x a",
            "exec -a name x a",
            "exec -cl x a",
            "command -p x a",
            "time -p -o out x a",
            "nohup builtin x a",
            "timeout --signal=KILL -k 5 10 x a",
            "timeout --signal KILL 10 x a",
            "timeout --sig KILL --fore 10 x a",
            "env --unset X x a",
            "env --un=X --ignore-env x a",
            "nice -n 5 stdbuf -oL x a",
            "env -vu GIT_DIR x a",
            "env -iu A x a",
            "env -vC dir x a",
            "env --chdir=dir x a",
            "/usr/bin/env -u GIT_DIR x a",
            "/usr/bin/nohup x a"
        ]
    )
    fun `runs the command after the options, their values, and the operands of each wrapper`(line: String) {
        assertThat(unwrapped(line)).containsExactly("x", "a")
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "command -v x",
            "command -pV x",
            "env --version x",
            "env -S x",
            "env -vS x",
            "env -iS x",
            "env -S'x' y",
            "/usr/bin/env -S x",
            "env --split-string=x",
            "nice -10 x",
            "exec -z x",
            "timeout 10",
            "nohup --help x"
        ]
    )
    fun `does not run a command after a query, a string to split, an option that the table lacks, or a missing operand`(
        line: String
    ) {
        assertThat(unwrapped(line)).isEmpty()
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        quoteCharacter = '"',
        value = [
            "env | -vS | -S | 2 | STRING | false",
            "env | -S'x y' | -S | 1 | STRING | false",
            "env | -iS | -S | 2 | STRING | false",
            "env | --split-string=x | --split-string | 1 | STRING | false",
            "env | -vu | -u | 2 | VALUE | true",
            "env | -iu | -u | 2 | VALUE | true",
            "env | --unset=X | --unset | 1 | VALUE | true",
            "env | -i | -i | 1 | FLAG | true",
            "env | - | - | 1 | FLAG | true",
            "env | -C | -C | 2 | DIRECTORY | false",
            "env | -vC | -C | 2 | DIRECTORY | false",
            "env | -iC | -C | 2 | DIRECTORY | true",
            "env | --chdir=dir | --chdir | 1 | DIRECTORY | false",
            "env | --ch=dir | --chdir | 1 | DIRECTORY | false",
            "env | --split | --split-string | 2 | STRING | false",
            "env | --sp=x | --split-string | 1 | STRING | false",
            "env | --ignore-env | --ignore-environment | 1 | FLAG | true",
            "env | --un | --unset | 2 | VALUE | true",
            "command | -pv | -v | 1 | QUERY | false",
            "timeout | -k5 | -k | 1 | VALUE | false",
            "time | -po | -o | 2 | VALUE | false"
        ]
    )
    fun `reads the option that decides a group of short options or a value in the same word`(
        wrapper: String,
        word: String,
        name: String,
        words: Int,
        kind: ShellWrappers.Kind,
        environment: Boolean
    ) {
        val option = checkNotNull(ShellWrappers.of(wrapper)?.option(word))

        assertThat(listOf(option.name, option.words, option.kind, option.environment))
            .containsExactly(name, words, kind, environment)
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = ["env | -x", "env | --version", "env | --debug=x", "env | --", "nice | -10", "nohup | -", "nohup | --h"]
    )
    fun `does not recognize an option that the table lacks`(
        wrapper: String,
        word: String
    ) {
        assertThat(ShellWrappers.of(wrapper)?.option(word)).isNull()
    }

    @Test
    fun `reads a prefix of a long option that the table lists both with and without a value`() {
        val wrapper = ShellWrappers.Wrapper("probe", long = setOf("--color"), valued = setOf("--color"))

        val kinds = listOf("--col=auto", "--col").map { wrapper.option(it)?.kind }

        assertThat(kinds).containsExactly(ShellWrappers.Kind.VALUE, ShellWrappers.Kind.FLAG)
        assertThat(wrapper.command(listOf("--col", "ls"))).containsExactly("ls")
    }

    @ParameterizedTest
    @ValueSource(strings = ["coproc x a", "noglob x a"])
    fun `keeps a wrapper with a status other than that of its command as the name`(line: String) {
        assertThat(unwrapped(line).first()).isEqualTo(line.substringBefore(' '))
    }
}

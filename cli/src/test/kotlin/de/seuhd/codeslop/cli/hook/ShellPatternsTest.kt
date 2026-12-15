package de.seuhd.codeslop.cli.hook

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource

/** The globs of the shell and of find, as the guard reads them (ADR 016). */
class ShellPatternsTest {
    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            "*ode-slop|code-slop|true",
            "code-sl?p|code-slop|true",
            "[c]ode-slop|code-slop|true",
            "[0-9a-f]*|code-slop|true",
            "[!x]ode-slop|code-slop|true",
            "[^c]ode-slop|code-slop|false",
            "code\\-slop|code-slop|true",
            "[]c]ode-slop|code-slop|true",
            "[[:alpha:]]ode-slop|code-slop|true",
            "*.[ch]|code-slop|false",
            "[c|[c|true",
            "x\\|x\\|true",
            "*|a/b|false"
        ]
    )
    fun `matches a name as the shell and find match a glob`(
        pattern: String,
        name: String,
        matches: Boolean
    ) {
        assertThat(ShellPatterns.glob(pattern).matches(name)).isEqualTo(matches)
    }

    @Test
    fun `matches any name for a glob that is not a valid regular expression, such as a range from z to a`() {
        assertThat(ShellPatterns.glob("[z-a]x").matches("code-slop")).isTrue()
    }

    @ParameterizedTest
    @ValueSource(strings = ["[[:digit:]]ode-slop", "[[=x=]]ode-slop", "[[.x.]]ode-slop"])
    fun `takes a bracket expression with a class for any one character, so that it may match`(pattern: String) {
        assertThat(ShellPatterns.glob(pattern).matches("code-slop")).isTrue()
        assertThat(ShellPatterns.glob(pattern).matches("code-slop/x")).isFalse()
    }
}

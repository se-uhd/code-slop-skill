package de.seuhd.codeslop.cli.config

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class TomlTest {
    @Test
    fun `reads tables, arrays of tables, and dotted keys`() {
        val config =
            Config(
                Toml.parse(
                    """
                    # a comment
                    title = "x" # a trailing comment
                    [tests]
                    exclude = ["a/**", 'b/*.kt',]
                    rules.T2b.prefixes = ["MAX_"]
                    [[tests.extra]]
                    name = "one"
                    [[tests.extra]]
                    name = "two"
                    """.trimIndent()
                )
            )

        assertThat(config.string("title")).isEqualTo("x")
        assertThat(config.strings("tests.exclude")).containsExactly("a/**", "b/*.kt")
        assertThat(config.strings("tests.rules.T2b.prefixes")).containsExactly("MAX_")
        assertThat(config.tables("tests.extra").map { it.string("name") }).containsExactly("one", "two")
    }

    @Test
    fun `reads numbers, booleans, inline tables, and multi-line strings`() {
        val config =
            Config(
                Toml.parse(
                    "a = 1_000\nb = -2.5\nc = true\nd = { e = 'f', g = 3 }\n" +
                        "h = \"\"\"\nline\\none\"\"\"\ni = '''raw\\n'''\n"
                )
            )

        assertThat(config.int("a")).isEqualTo(1000)
        assertThat(config.value("b")).isEqualTo(-2.5)
        assertThat(config.bool("c")).isTrue()
        assertThat(config.string("d.e")).isEqualTo("f")
        assertThat(config.int("d.g")).isEqualTo(3)
        assertThat(config.string("h")).isEqualTo("line\none")
        assertThat(config.string("i")).isEqualTo("raw\\n")
    }

    @Test
    fun `names the line of an error`() {
        assertThatThrownBy { Toml.parse("a = 1\na = 2\n") }
            .isInstanceOf(Toml.TomlException::class.java)
            .hasMessageStartingWith("line 2:")
    }
}

package de.seuhd.codeslop.cli

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class OptionsTest {
    private val valued = setOf("--root", "--config")
    private val known = setOf("--check")

    @Test
    fun `reads a value after its option or after an equals sign`() {
        val options = Options.parse(listOf("--root", "a", "--config=b=c"), valued, known)

        assertThat(listOf(options.value("--root"), options.value("--config"))).containsExactly("a", "b=c")
        assertThat(options.value("--other")).isNull()
    }

    @Test
    fun `reads flags and positional arguments, and only positional ones after a double dash`() {
        val options = Options.parse(listOf("x", "-y", "--check", "--", "--root", "--check", "z"), valued, known)

        assertThat(options.flag("--check")).isTrue()
        assertThat(options.value("--root")).isNull()
        assertThat(options.positional).containsExactly("x", "-y", "--root", "--check", "z")
    }

    @Test
    fun `accepts any flag when the subcommand names none`() {
        val options = Options.parse(listOf("--anything", "--other=x"), valued)

        assertThat(options.flag("--anything")).isTrue()
        assertThat(options.flag("--other=x")).isTrue()
        assertThat(options.flag("--check")).isFalse()
    }

    @Test
    fun `asks for the usage with --help anywhere before a double dash`() {
        assertThat(Options.help(listOf("a", "--root", "--help"))).isTrue()
        assertThat(Options.help(listOf("a", "--", "--help"))).isFalse()
        assertThat(Options.help(listOf("--helpful"))).isFalse()
    }

    @Test
    fun `rejects an unknown flag and an option without its value`() {
        assertThatThrownBy { Options.parse(listOf("--nonsense"), valued, known) }
            .isInstanceOf(UsageException::class.java)
        assertThatThrownBy { Options.parse(listOf("a", "--root"), valued, known) }
            .isInstanceOf(UsageException::class.java)
    }
}

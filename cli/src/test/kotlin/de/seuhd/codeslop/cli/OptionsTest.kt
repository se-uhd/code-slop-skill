package de.seuhd.codeslop.cli

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.assertj.core.api.Assertions.catchThrowable
import org.junit.jupiter.api.Test

class OptionsTest {
    private val valued = setOf("--root", "--config")
    private val known = setOf("--check")

    private fun refusal(parse: () -> Options): String? = (catchThrowable { parse() } as? UsageException)?.kind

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
    fun `rejects every flag when the subcommand names none`() {
        val options = Options.parse(listOf("--root", "a", "b"), valued)

        assertThat(options.positional).containsExactly("b")
        assertThat(refusal { Options.parse(listOf("--anything"), valued) }).isEqualTo("unknown-option")
        assertThat(refusal { Options.parse(listOf("--other=x"), valued) }).isEqualTo("unknown-option")
    }

    @Test
    fun `asks for the usage with --help anywhere before a double dash`() {
        assertThat(Options.help(listOf("a", "--root", "--help"))).isTrue()
        assertThat(Options.help(listOf("a", "--", "--help"))).isFalse()
        assertThat(Options.help(listOf("--helpful"))).isFalse()
    }

    @Test
    fun `keeps the options of a command without arguments, and names the first argument that is left`() {
        val options = Options.parse(listOf("--root", "a"), valued)

        assertThat(options.withoutArguments("check-x")).isSameAs(options)
        assertThatThrownBy { Options.parse(listOf("first", "--root", "a", "next"), valued).withoutArguments("check-x") }
            .isInstanceOf(UsageException::class.java)
            .hasMessageContainingAll("check-x", "first")
            .hasMessageNotContaining("next")
    }

    @Test
    fun `rejects an unknown flag and an option without its value`() {
        assertThat(refusal { Options.parse(listOf("--nonsense"), valued, known) }).isEqualTo("unknown-option")
        assertThat(refusal { Options.parse(listOf("a", "--root"), valued, known) }).isEqualTo("missing-option-value")
    }
}

package de.seuhd.codeslop.cli.check

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class EscapeHatchTest {
    private val known = setOf("T3", "N5", "CM2")
    private val bare = EscapeHatch(emptyList(), known)
    private val pointer =
        EscapeHatch.from(Config(Toml.parse("[escape-hatch]\nafter = ['ADR-\\d{3} ']\n")), known)

    @Test
    fun `an escape hatch at the start of a line with known rules and a reason exempts these rules`() {
        val hatch = bare.parse("code-slop: allow T3, N5 the fake answers late")

        assertThat(hatch).isEqualTo(EscapeHatch.Allow("", false, setOf("T3", "N5"), "the fake answers late"))
    }

    @Test
    fun `an escape hatch without a rule, with an unknown rule, or without a reason is invalid`() {
        val hatches =
            listOf("code-slop: allow", "code-slop: allow X9 some reason here", "code-slop: allow-file T3 why")
                .map { bare.parse(it) }

        assertThat(hatches).allMatch { it is EscapeHatch.Invalid }
    }

    @Test
    fun `an escape hatch after text is invalid, unless the repository names that text as a form`() {
        val after = "ADR-024 code-slop: allow N5 the record states the reason"

        assertThat(bare.parse(after)).isInstanceOf(EscapeHatch.Invalid::class.java)
        assertThat(pointer.parse(after)).isInstanceOf(EscapeHatch.Allow::class.java)
        assertThat(pointer.parse("code-slop: allow N5 the record states the reason"))
            .isInstanceOf(EscapeHatch.Invalid::class.java)
    }

    @Test
    fun `the lines of a comment lose their markers before the escape hatch is read`() {
        val found = bare.find("/**\n * One line.\n * code-slop: allow-file CM2 the license text stays verbatim */")

        assertThat(found.map { it.index to (it.value as EscapeHatch.Allow).file }).containsExactly(2 to true)
    }

    @Test
    fun `a follows marker names a path and a function`() {
        assertThat(bare.parse("code-slop: follows src/a.ts#apply sha256:0a1b")).isInstanceOf(
            EscapeHatch.Follows::class.java
        )
        assertThat(bare.parse("code-slop: follows")).isNull()
    }
}

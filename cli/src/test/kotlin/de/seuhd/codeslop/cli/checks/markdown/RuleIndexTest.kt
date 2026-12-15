package de.seuhd.codeslop.cli.checks.markdown

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource
import org.junit.jupiter.params.provider.ValueSource

class RuleIndexTest {
    private val settings =
        RuleIndexSettings(
            ".claude/rules/",
            listOf("CLAUDE.md"),
            emptyList(),
            alignedTable = false,
            blankLines = false,
            command = RuleIndex.COMMAND
        )
    private val rule = listOf("---", "description: \"one two\"", "paths:", "  - \"src/**\"", "---")

    private fun render(
        lineLength: Int,
        text: String
    ): String = RuleIndex(mapOf("a.md" to rule), settings, lineLength).render("CLAUDE.md", text)

    @ParameterizedTest(name = "{0}")
    @MethodSource("wraps")
    fun `a word that fits the line length stays on the line, and a longer one wraps`(
        lineLength: Int,
        list: String
    ) {
        val text = "${RuleIndex.BEGIN}\nold\n${RuleIndex.END}\n"

        assertThat(render(lineLength, text)).isEqualTo("${RuleIndex.BEGIN}\n$list\n${RuleIndex.END}\n")
    }

    @ParameterizedTest
    @ValueSource(strings = ["intro", "${RuleIndex.END}\n${RuleIndex.BEGIN}", RuleIndex.BEGIN])
    fun `a target without both lines in their order cannot hold the list`(text: String) {
        assertThatThrownBy { render(120, text) }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("CLAUDE.md")
    }

    @Test
    fun `a begin line that is also the end line cannot hold the list`() {
        val same = settings.copy(begin = "<!-- rules -->", end = "<!-- rules -->")

        assertThatThrownBy { RuleIndex(mapOf("a.md" to rule), same, 120).render("CLAUDE.md", "<!-- rules -->\n") }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `a path of absent-paths does not have to match a file, and any other path must match one`() {
        val paths = listOf("---", "description: \"d\"", "paths:", "  - \"src/**\"", "  - \"gen/out.txt\"", "---")
        val unmatched = { absent: List<String> ->
            RuleIndex(mapOf("a.md" to paths), settings.copy(absentPaths = absent), 120).unmatched(listOf("src/a.kt"))
        }

        assertThat(unmatched(listOf("gen/out.txt"))).isEmpty()
        assertThat(unmatched(emptyList()).map { it.first }).containsExactly(".claude/rules/a.md")
    }

    companion object {
        @JvmStatic
        fun wraps(): List<Arguments> =
            listOf(Arguments.of(17, "- `a.md`: one two"), Arguments.of(16, "- `a.md`: one\n  two"))
    }
}

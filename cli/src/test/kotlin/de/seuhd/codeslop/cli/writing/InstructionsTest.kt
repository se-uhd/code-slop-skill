package de.seuhd.codeslop.cli.writing

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

/** The files of the kind `instruction`, and the passages of the prose fields of a catalog. */
class InstructionsTest {
    @ParameterizedTest
    @ValueSource(
        strings = [
            "SKILL.md",
            "plugins/a/skills/review/SKILL.md",
            "plugins/a/skills/review/references/briefs.md",
            ".claude/skills/review/references/deep/template.md",
            "AGENTS.md",
            "web/CLAUDE.md",
            ".claude/rules/tests.md",
            "app/.claude/agents/reviewer.md",
            ".claude/commands/release.md",
            "plugins/code-slop/rules/tests.toml",
            "rules/writing.toml"
        ]
    )
    fun `an instruction is a skill, a file of its references, a file of an agent, or a catalog`(path: String) {
        assertThat(Instructions.covers(path)).isTrue()
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "README.md",
            "docs/design.md",
            "plugins/a/skills/review/scripts/run.md",
            "plugins/a/skills/review/references/data.json",
            ".claude/settings.json",
            "rules/ai-slop/general.md",
            "rules/nested/tests.toml",
            "config/code-slop.toml"
        ]
    )
    fun `a document, a script, a setting, and another file of TOML are no instructions`(path: String) {
        assertThat(Instructions.covers(path)).isFalse()
    }

    @Test
    fun `a catalog gives one passage for each prose field of a rule or a group, at the line of its text`() {
        val text =
            "# The catalog.\n[source]\ntitle = \"Not a rule\"\n\n[[group]]\nid = \"G\"\ntitle = \"The group\"\n\n" +
                "[[rule]]\nid = \"R1\"\ntitle = \"One line\"\nprinciple = \"\"\"\nThe first line \\\n" +
                "goes on \\\"here\\\" and \\u2014 there.\\\n\"\"\"\npatterns = ['^x']\n" +
                "fix = 'A literal \\u2014 string.'\nexemption = \"\"\"The same line.\"\"\"\n" +
                "rationale = '''\nA literal \\ block.\n'''\njudgment = \"A review decides.\"\n" +
                "[rule.table]\nfix = \"Not a field of a rule.\"\n"

        val passages = Instructions.passages("rules/a.toml", text)

        assertThat(passages.map { it.kind }).containsOnly(TextKind.INSTRUCTION)
        assertThat(passages.map { it.line to it.lines }).containsExactly(
            7 to listOf("The group"),
            11 to listOf("One line"),
            13 to listOf("The first line", "goes on \"here\" and — there."),
            17 to listOf("A literal \\u2014 string."),
            18 to listOf("The same line."),
            20 to listOf("A literal \\ block."),
            22 to listOf("A review decides.")
        )
    }

    @Test
    fun `a string that does not close, and an escape that TOML does not know, keep their text`() {
        val text = "[[rule]]\nprinciple = \"\"\"\nAn open \\q string\nwith a second line"

        assertThat(Instructions.passages("rules/a.toml", text).single().let { it.line to it.lines })
            .isEqualTo(3 to listOf("An open \\q string", "with a second line"))
    }

    @Test
    fun `a line that ends with an escaped backslash keeps its line break`() {
        val text = "[[rule]]\nfix = \"\"\"\nA path ends with \\\\\nThe next line.\"\"\"\n"

        assertThat(Instructions.passages("rules/a.toml", text).single().lines)
            .containsExactly("A path ends with \\", "The next line.")
    }

    @Test
    fun `the strings of other fields, a bare quote, a literal backslash, and an open string keep to the format`() {
        val text =
            "[[reference]]\ntitle = \"Not a rule\"\n[[rule]]\nquotes = '''\n[x]\n'''\n" +
                "exemption = \"\"\nprinciple = \"\"\"\nIt says \"hi\" there.\n\"\"\"\nfix = 'A path \\'\n" +
                "rationale = '''\nends with \\\n" +
                "the next line.\n'''\ntitle = \"open\nprinciple = \"next\"\n"

        assertThat(Instructions.passages("rules/a.toml", text).map { it.line to it.lines }).containsExactly(
            9 to listOf("It says \"hi\" there."),
            11 to listOf("A path \\"),
            13 to listOf("ends with \\", "the next line."),
            16 to listOf("open"),
            17 to listOf("next")
        )
    }

    @Test
    fun `a Markdown file gives its blocks as instructions`() {
        val passages = Instructions.passages("AGENTS.md", "# Agents\n\nRun the build.\n")

        assertThat(passages.map { it.kind to it.line }).containsExactly(
            TextKind.INSTRUCTION to 1,
            TextKind.INSTRUCTION to 3
        )
    }
}

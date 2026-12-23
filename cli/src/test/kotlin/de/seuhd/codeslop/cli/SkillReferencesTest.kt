package de.seuhd.codeslop.cli

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.io.path.readLines

/**
 * The lengths of the instructions for agents: under Anthropic's skill authoring best practices
 * (https://docs.claude.com/en/docs/agents-and-tools/agent-skills/best-practices), a SKILL.md has at most 500 lines, and
 * a reference file of more than 100 lines opens with a table of contents. Under the memory docs of Claude Code
 * (https://code.claude.com/docs/en/memory), CLAUDE.md with the AGENTS.md that it imports has at most 200 lines.
 */
class SkillReferencesTest {
    private val root: Path = Path.of(System.getProperty("user.dir")).parent
    private val skills: Path = root.resolve("plugins/code-slop/skills")

    private fun references(): List<Path> =
        Files.walk(skills).use { files ->
            files.filter { it.parent.fileName.toString() == "references" && it.extension == "md" }.toList()
        }

    @Test
    fun `a reference of more than 100 lines lists each of its sections above the first one`() {
        val long = references().filter { it.readLines().size > CONTENTS_LINES }

        assertThat(long).isNotEmpty()
        assertThat(long).allSatisfy { path ->
            val lines = path.readLines()
            val first = lines.indexOfFirst { it.startsWith("## ") }
            val top = lines.take(first).joinToString(" ").replace(WHITESPACE, " ")
            val headings = lines.filter { it.startsWith("## ") }.map { it.removePrefix("## ") }
            assertThat(headings).allSatisfy { assertThat(top).contains("[$it](#${anchor(it)})") }
        }
    }

    @Test
    fun `the main file of each skill has at most 500 lines`() {
        val files = Files.list(skills).use { dirs -> dirs.map { it.resolve("SKILL.md") }.toList() }

        assertThat(files).isNotEmpty().allSatisfy { assertThat(it.readLines()).hasSizeLessThanOrEqualTo(SKILL_LINES) }
    }

    @Test
    fun `the memory file of Claude Code and the file that it imports have at most 200 lines together`() {
        val claude = root.resolve("CLAUDE.md").readLines()

        assertThat(claude).contains("@AGENTS.md")
        assertThat(claude.size + root.resolve("AGENTS.md").readLines().size).isLessThanOrEqualTo(MEMORY_LINES)
    }

    private fun anchor(heading: String): String =
        heading
            .lowercase()
            .replace(Regex("[^\\w\\- ]"), "")
            .replace(' ', '-')

    private companion object {
        const val CONTENTS_LINES = 100
        const val SKILL_LINES = 500
        const val MEMORY_LINES = 200
        val WHITESPACE = Regex("\\s+")
    }
}

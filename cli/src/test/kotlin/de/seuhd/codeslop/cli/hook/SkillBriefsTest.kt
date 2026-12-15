package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.config.Config
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.io.path.readText

/**
 * The briefs that a skill gives its subagents pass the rules that block a brief. The briefs are the text blocks in
 * `references/briefs.md`, which the instruction checks skip as code blocks. Without this test, the brief hook could
 * refuse a brief of a skill in a repository that switches that hook on.
 */
class SkillBriefsTest {
    @TempDir
    lateinit var work: Path

    private val skills: Path = Path.of(System.getProperty("user.dir")).parent.resolve("plugins/code-slop/skills")

    private fun briefs(): Map<String, String> =
        Files
            .list(skills)
            .use { dirs -> dirs.toList() }
            .map { it.resolve("references/briefs.md") }
            .filter(Files::isRegularFile)
            .flatMap { file ->
                val text = file.readText()
                BLOCK
                    .findAll(text)
                    .map { block ->
                        val heading = HEADING.findAll(text.substring(0, block.range.first)).last().groupValues[1]
                        "${skills.relativize(file).invariantSeparatorsPathString}: $heading" to block.groupValues[1]
                    }.toList()
            }.toMap()

    @Test
    fun `each brief of a skill passes the rules that block a brief`() {
        val briefs = briefs()
        val blocking =
            briefs.mapValues { (label, text) ->
                TextRules.bundled
                    .check(work, Config.EMPTY, SessionText.BRIEF, listOf(Text(label, text)))
                    .blocking
                    .map { it.toString() }
            }

        assertThat(briefs.keys).contains(
            "adversarial-review/references/briefs.md: Brief of a reviewer",
            "adversarial-review-diff/references/briefs.md: Addition to the brief of a reviewer of a change",
            "adversarial-review-diff/references/briefs.md: Addition for the area documentation",
            "adversarial-review-diff/references/briefs.md: Line of the run",
            "adversarial-review/references/briefs.md: Brief of the disproving pass",
            "adversarial-review/references/briefs.md: Brief of the verification pass"
        )
        assertThat(blocking.filterValues { it.isNotEmpty() }).isEmpty()
    }

    private companion object {
        val BLOCK = Regex("^```text\\n(.*?)^```$", setOf(RegexOption.MULTILINE, RegexOption.DOT_MATCHES_ALL))
        val HEADING = Regex("^## (.+)$", RegexOption.MULTILINE)
    }
}

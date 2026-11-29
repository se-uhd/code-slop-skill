package de.seuhd.codeslop.cli.writing

import de.seuhd.codeslop.cli.catalog.Catalog
import de.seuhd.codeslop.cli.catalog.Detection
import de.seuhd.codeslop.cli.check.AvoidedWords
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/** The cases of the detectors that the examples of the catalog leave out. */
class WritingDetectorsTest {
    private val rules = WritingRule.of(Catalog.bundled).associateBy { it.id }

    private fun found(
        id: String,
        passages: List<Passage>,
        context: WritingContext = WritingContext(),
        properNouns: Set<String> = emptySet()
    ): List<Pair<String, Int>> =
        Writing(listOf(rules.getValue(id)), context).findings(passages, Detection.entries.toSet(), properNouns).map {
            it.path to it.line
        }

    private fun doc(text: String) = Sources.markdown("a.md", text.lines())

    private fun comment(vararg lines: String) = listOf(Passage(TextKind.COMMENT, "a.kt", 7, lines.toList()))

    @Test
    fun `a character counts once per line, outside quotations, and in a range`() {
        val lines = comment("a \u2014 b \u2014 c", "\"a \u2014 b\"", "a \u2192 b")

        assertThat(found("W1", lines)).containsExactly("a.kt" to 7, "a.kt" to 9)
        assertThat(found("W1", doc("> a \u2014 quote"))).isEmpty()
    }

    @Test
    fun `a word of a rule gives way to the same word of the repository where a check of that word fails`() {
        val words = AvoidedWords(mapOf("footgun" to "the mistake"))
        val context = WritingContext(words, vocabularyKinds = setOf(TextKind.COMMENT))

        assertThat(found("W22", comment("a footgun"), context)).isEmpty()
        assertThat(found("W22", comment("a footgun"), WritingContext(words))).containsExactly("a.kt" to 7)
        assertThat(found("W22", comment("under the hood"), context)).containsExactly("a.kt" to 7)
        assertThat(found("W4", listOf(Passage(TextKind.MESSAGE, "src/a.kt", 1, listOf("a footgun"))), context))
            .containsExactly("src/a.kt" to 1)
        val quoted = Passage(TextKind.MESSAGE, "src/a.kt", 1, listOf("a footgun"), Passage.Role.QUOTE)
        assertThat(found("W4", listOf(quoted), context)).isEmpty()
    }

    @Test
    fun `the maximum length of a sentence comes from the repository before the rule`() {
        val long = comment((1..20).joinToString(" ") { "word" } + ".")

        assertThat(found("W3", long)).isEmpty()
        assertThat(found("W3", long, WritingContext(maxSentenceWords = 19))).containsExactly("a.kt" to 7)
    }

    @Test
    fun `a pattern applies in its scope`() {
        assertThat(found("W10", doc("## How it works\n\nHow it works is told here."))).containsExactly("a.md" to 1)
        assertThat(found("W10", doc("## How to release\n\n## How do the hooks run\n\n# What it does"))).isEmpty()
        assertThat(found("W16", doc("A start. Imagine a world.\n\nImagine a world."))).containsExactly("a.md" to 3)
        assertThat(
            found("W6", Sources.commit("c", "fix: a\n\n- Keep it. This commit adds b"))
        ).containsExactly("c" to 3)
        assertThat(found("W6", Sources.commit("c", "fix: a\n\n- Add what this commit adds"))).isEmpty()
        assertThat(found("W37", doc("| Not a. Not b. Just c. |"))).isEmpty()
        assertThat(found("W5", comment("Prints \"I think so\"", "I/O and I-beams"))).isEmpty()
        assertThat(found("W5", comment("a line", "I think so"))).containsExactly("a.kt" to 8)
    }

    @Test
    fun `a heading in title case names its words, and proper nouns and lowercase words keep sentence case`() {
        val text =
            "## Running The Tests Locally\n\n## Use American English consistently\n\n## Claude Code Hooks\n\n" +
                "## About\n\nThe Claude Code docs."

        assertThat(found("W11", doc(text))).containsExactly("a.md" to 1)
        assertThat(found("W11", doc("## Running The Tests"), properNouns = setOf("Running", "Tests"))).isEmpty()
        assertThat(
            found(
                "W11",
                doc(
                    "## API: Running The Tests Locally\n\n# Running The Tests Locally\n\n" +
                        "## Spelling (American vs. British)"
                )
            )
        ).containsExactly("a.md" to 1)
        assertThat(found("W11", doc("## FR-10 Raise Kitty Balance\n\nThe Kitty grows."))).isEmpty()
    }

    @Test
    fun `a run of fragments, openings, or anaphora needs its minimum length`() {
        assertThat(found("W31", doc("Fast. Simple."))).isEmpty()
        assertThat(found("W38", doc("The first a.\n\n## B\n\nThe second b."))).isEmpty()
        assertThat(found("W38", doc("The first a.\n\nThe second b."))).containsExactly("a.md" to 3)
        assertThat(found("W40", doc("It checks a. It checks b. It reads c."))).isEmpty()
        assertThat(found("W40", doc("It checks a. It checks b. It checks c."))).containsExactly("a.md" to 1)
        assertThat(found("W40", doc("- It checks a.\n- It checks b.\n- It checks c."))).containsExactly("a.md" to 1)
    }

    @Test
    fun `a list bolds the first words of most of its items to count`() {
        assertThat(found("W41", doc("- **a**: x\n- **b**: y\n- c"))).containsExactly("a.md" to 1)
        assertThat(found("W41", doc("- **a**: x\n- b\n- c"))).isEmpty()
        assertThat(found("W41", doc("- **a**: x\n- **b**: y"))).isEmpty()
    }

    @Test
    fun `a rule without a detector of the registry finds nothing, and the findings are sorted by line`() {
        val rule = rules.getValue("W7")
        val writing = Writing(listOf(rule), detectors = emptyList())

        assertThat(writing.findings(comment("quietly"))).isEmpty()
        assertThat(
            Writing(
                listOf(rules.getValue("W7"), rules.getValue("W18"))
            ).findings(comment("utilize", "effortlessly")).map {
                it.rule
            }
        ).containsExactly("W18", "W7")
        assertThat(WritingDetectors.byName("words")?.name).isEqualTo("words")
        assertThat(WritingDetectors.byName(null)).isNull()
    }

    @Test
    fun `a rule reads its data from the catalog`() {
        val rule = rules.getValue("W1")

        assertThat(rule.ranges).contains(0x2190..0x21A8, 0x27F0..0x27FF).noneMatch { 0x21E7 in it || 0x21B5 in it }
        assertThat(rule.characters).contains(0x2014)
        assertThat(rules.getValue("W3").maxWords).isEqualTo(35)
        assertThat(rules.getValue("W7").minRun).isEqualTo(2)
        assertThat(rule.unknownKinds).isEmpty()
        assertThat(rule.finding(comment("a").single(), 3, "uses X").message).isEqualTo("uses X (W1: ${rule.title})")
    }
}

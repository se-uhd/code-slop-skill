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

        assertThat(found("no-typographic-characters", lines)).containsExactly("a.kt" to 7, "a.kt" to 9)
        assertThat(found("no-typographic-characters", doc("> a \u2014 quote"))).isEmpty()
    }

    @Test
    fun `a word of a rule gives way to the same word of the repository where a check of that word fails`() {
        val words = AvoidedWords(mapOf("footgun" to "the mistake"))
        val context = WritingContext(words, vocabularyKinds = setOf(TextKind.COMMENT))

        assertThat(found("no-figurative-jargon", comment("a footgun"), context)).isEmpty()
        assertThat(
            found("no-figurative-jargon", comment("a footgun"), WritingContext(words))
        ).containsExactly("a.kt" to 7)
        assertThat(found("no-figurative-jargon", comment("under the hood"), context)).containsExactly("a.kt" to 7)
        assertThat(
            found(
                "no-avoided-words-in-messages",
                listOf(Passage(TextKind.MESSAGE, "src/a.kt", 1, listOf("a footgun"))),
                context
            )
        ).containsExactly("src/a.kt" to 1)
        val quoted = Passage(TextKind.MESSAGE, "src/a.kt", 1, listOf("a footgun"), Passage.Role.QUOTE)
        assertThat(found("no-avoided-words-in-messages", listOf(quoted), context)).isEmpty()
    }

    @Test
    fun `the maximum length of a sentence comes from the repository before the rule`() {
        val long = comment((1..20).joinToString(" ") { "word" } + ".")

        assertThat(found("sentence-within-word-limit", long)).isEmpty()
        assertThat(
            found("sentence-within-word-limit", long, WritingContext(maxSentenceWords = 19))
        ).containsExactly("a.kt" to 7)
    }

    @Test
    fun `a pattern applies in its scope`() {
        assertThat(
            found("no-question-headings", doc("## How it works\n\nHow it works is told here."))
        ).containsExactly("a.md" to 1)
        assertThat(
            found("no-question-headings", doc("## How to release\n\n## How do the hooks run\n\n# What it does"))
        ).isEmpty()
        assertThat(
            found("no-imagine-openings", doc("A start. Imagine a world.\n\nImagine a world."))
        ).containsExactly("a.md" to 3)
        assertThat(
            found("no-self-announcement", Sources.commit("c", "fix: a\n\n- Keep it. This commit adds b"))
        ).containsExactly("c" to 3)
        assertThat(
            found("no-self-announcement", Sources.commit("c", "fix: a\n\n- Add what this commit adds"))
        ).isEmpty()
        assertThat(found("no-narrowing-denials", doc("| Not a. Not b. Just c. |"))).isEmpty()
        assertThat(found("no-first-person-voice", comment("Prints \"I think so\"", "I/O and I-beams"))).isEmpty()
        assertThat(found("no-first-person-voice", comment("a line", "I think so"))).containsExactly("a.kt" to 8)
    }

    @Test
    fun `a heading in title case names its words, and proper nouns and lowercase words keep sentence case`() {
        val text =
            "## Running The Tests Locally\n\n## Use American English consistently\n\n## Claude Code Hooks\n\n" +
                "## About\n\nThe Claude Code docs."

        assertThat(found("sentence-case-headings", doc(text))).containsExactly("a.md" to 1)
        assertThat(
            found("sentence-case-headings", doc("## Running The Tests"), properNouns = setOf("Running", "Tests"))
        ).isEmpty()
        assertThat(
            found(
                "sentence-case-headings",
                doc(
                    "## API: Running The Tests Locally\n\n# Running The Tests Locally\n\n" +
                        "## Spelling (American vs. British)"
                )
            )
        ).containsExactly("a.md" to 1)
        assertThat(found("sentence-case-headings", doc("## FR-10 Raise Kitty Balance\n\nThe Kitty grows."))).isEmpty()
    }

    @Test
    fun `a run of fragments, openings, or anaphora needs its minimum length`() {
        assertThat(found("no-punchy-fragments", doc("Fast. Simple."))).isEmpty()
        assertThat(found("no-disguised-enumeration", doc("The first a.\n\n## B\n\nThe second b."))).isEmpty()
        assertThat(found("no-disguised-enumeration", doc("The first a.\n\nThe second b."))).containsExactly("a.md" to 3)
        assertThat(found("no-repeated-openings", doc("It checks a. It checks b. It reads c."))).isEmpty()
        assertThat(
            found("no-repeated-openings", doc("It checks a. It checks b. It checks c."))
        ).containsExactly("a.md" to 1)
        assertThat(
            found("no-repeated-openings", doc("- It checks a.\n- It checks b.\n- It checks c."))
        ).containsExactly("a.md" to 1)
    }

    @Test
    fun `an item that opens with a label before a colon belongs to a list of labels and ends a run of openings`() {
        val labels =
            listOf(
                "- Result for Mattermost: The newest tag is v12.1.0.\n- Result for pi: Tags exist up to v1.6.0.\n" +
                    "- Result for `npm`: The newest version is 1.5.0.",
                "- Result for `!` commands (ADR-001): `!echo` fired `user_bash`.\n" +
                    "- Result for a fork (ADR-010): The file holds the entries.\n- Result for images (ADR-005): A PNG.",
                "- **Result for Go**: The module is 1.2.\n- **Result for Rust**: The crate is 0.3.\n" +
                    "- **Result for Java**: The jar is 2.0."
            )
        val plain = "- The function reads a.\n- The function parses b.\n- The function writes c."

        assertThat(labels.flatMap { found("no-repeated-openings", doc(it)) }).isEmpty()
        assertThat(found("no-repeated-openings", doc(plain))).containsExactly("a.md" to 1)
        assertThat(
            found("no-repeated-openings", doc("- The function reads a.\n- Note: The function is new.\n$plain"))
        ).containsExactly("a.md" to 3)
        assertThat(
            found("no-repeated-openings", doc("- The function reads a.\n- The function: b.\n- The function writes c."))
        ).isEmpty()
        assertThat(
            found(
                "no-repeated-openings",
                doc("- The function reads a:b.\n- The function reads c. Note: d\n- The function reads e.")
            )
        ).containsExactly("a.md" to 1)
    }

    @Test
    fun `a list bolds the first words of most of its items to count`() {
        assertThat(found("no-bold-item-openings", doc("- **a**: x\n- **b**: y\n- c"))).containsExactly("a.md" to 1)
        assertThat(found("no-bold-item-openings", doc("- **a**: x\n- b\n- c"))).isEmpty()
        assertThat(found("no-bold-item-openings", doc("- **a**: x\n- **b**: y"))).isEmpty()
    }

    @Test
    fun `a rule without a detector of the registry finds nothing, and the findings are sorted by line`() {
        val rule = rules.getValue("no-magic-adverbs")
        val writing = Writing(listOf(rule), detectors = emptyList())

        assertThat(writing.findings(comment("quietly"))).isEmpty()
        assertThat(
            Writing(
                listOf(rules.getValue("no-magic-adverbs"), rules.getValue("no-inflated-verbs"))
            ).findings(comment("utilize", "effortlessly")).map {
                it.rule
            }
        ).containsExactly("no-inflated-verbs", "no-magic-adverbs")
        assertThat(WritingDetectors.byName("words")?.name).isEqualTo("words")
        assertThat(WritingDetectors.byName(null)).isNull()
    }

    @Test
    fun `a rule reads its data from the catalog`() {
        val rule = rules.getValue("no-typographic-characters")

        assertThat(rule.ranges).contains(0x2190..0x21A8, 0x27F0..0x27FF).noneMatch { 0x21E7 in it || 0x21B5 in it }
        assertThat(rule.characters).contains(0x2014)
        assertThat(rules.getValue("sentence-within-word-limit").maxWords).isEqualTo(35)
        assertThat(rules.getValue("no-magic-adverbs").minRun).isEqualTo(2)
        assertThat(rule.unknownKinds).isEmpty()
        assertThat(
            rule.finding(comment("a").single(), 3, "uses X").message
        ).isEqualTo("uses X (no-typographic-characters: ${rule.title})")
    }
}

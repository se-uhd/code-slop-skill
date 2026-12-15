package de.seuhd.codeslop.cli.writing

import de.seuhd.codeslop.cli.catalog.Catalog
import de.seuhd.codeslop.cli.catalog.Detection
import de.seuhd.codeslop.cli.check.AvoidedWords
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource

/** Each example of the writing catalog: the detector of its rule finds the bad text and not the good text. */
class WritingExamplesTest {
    @ParameterizedTest(name = "{0} {1}")
    @MethodSource("examples")
    fun `the detector finds the bad example of its rule and not the good one`(
        id: String,
        kind: String,
        bad: String,
        good: String
    ) {
        val rule = rules.single { it.id == id }
        val writing = Writing(listOf(rule), CONTEXT)
        val detections = Detection.entries.toSet()

        assertThat(writing.findings(passages(kind, bad), detections).map { it.rule }).contains(id)
        assertThat(writing.findings(passages(kind, good), detections)).isEmpty()
    }

    @Test
    fun `every rule of a detector has an example for each of its kinds`() {
        val missing =
            rules.filter { it.detection != Detection.JUDGMENT }.flatMap { rule ->
                rule.kinds
                    .filter { kind ->
                        rule.examples.none { it.kind in WritingRule.exampleKinds(kind) }
                    }.map { "${rule.id} ${it.key}" }
            }

        assertThat(missing).isEmpty()
    }

    companion object {
        private val rules = WritingRule.of(Catalog.bundled)
        private val CONTEXT = WritingContext(AvoidedWords(mapOf("escape hatch" to "exemption")))

        @JvmStatic
        fun examples(): List<Arguments> =
            rules.flatMap { rule ->
                rule.examples.map { Arguments.of(rule.id, it.kind, it.bad.orEmpty(), it.good.orEmpty()) }
            }

        /** The passages of an example of [kind], read as the check for that kind reads its text. */
        fun passages(
            kind: String,
            text: String
        ): List<Passage> =
            when (val textKind = TextKind.of(kind)) {
                TextKind.COMMIT -> {
                    Sources.commit("commit 1234567", text)
                }

                TextKind.DOC -> {
                    Sources.markdown("doc.md", text.lines())
                }

                TextKind.INSTRUCTION -> {
                    Instructions.passages("SKILL.md", text)
                }

                TextKind.POST, TextKind.BRIEF, TextKind.REPORT, TextKind.REPLY -> {
                    Sources
                        .markdown(
                            "$kind.md",
                            text.lines()
                        ).map { it.copy(kind = textKind) }
                }

                TextKind.MESSAGE -> {
                    listOf(Passage(TextKind.MESSAGE, "Main.kt", 1, text.lines()))
                }

                else -> {
                    listOf(Passage(TextKind.COMMENT, "Main.kt", 1, text.lines()))
                }
            }
    }
}

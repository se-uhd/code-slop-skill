package de.seuhd.codeslop.cli.writing.detectors

import de.seuhd.codeslop.cli.writing.Passage
import de.seuhd.codeslop.cli.writing.Prose
import de.seuhd.codeslop.cli.writing.Sentence
import de.seuhd.codeslop.cli.writing.WritingContext
import de.seuhd.codeslop.cli.writing.WritingDetector
import de.seuhd.codeslop.cli.writing.WritingFinding
import de.seuhd.codeslop.cli.writing.WritingRule

/**
 * Finds the passages of a reply or a report that put work off or leave it open (rule `no-deferred-work`), which the
 * hooks ask the agent about (ADR 019). It quotes each sentence that matches `patterns`, such as `in a later PR`, and
 * each item under a label that matches, such as `Next steps:`. Italics, alerts, checked or struck items, code,
 * quotations, and reported speech that matches `reported`, with the text that it introduces, do not give a finding. A
 * sentence that matches `negations` answers the question, and `done` marks an item as done. A passage that matches
 * `reasons`, such as `waits for`, sets [WritingFinding.reason], which an answer skips.
 */
class DeferralsDetector : WritingDetector {
    override val name = "deferrals"

    override fun find(
        rule: WritingRule,
        passages: List<Passage>,
        context: WritingContext
    ): List<WritingFinding> {
        val forms = Forms(rule)
        val reported = forms.reported(passages)
        val labels =
            passages.indices
                .filter { it !in reported && forms.label(passages[it]) != null }
                .associateWith { forms.below(passages, it) }
        val items = labels.flatMap { (index, below) -> forms.items(passages[index], below.map(passages::get)) }
        val listed = labels.values.flatten().toSet()
        val sentences =
            passages.indices
                .filter { it !in reported && it !in listed }
                .flatMap { forms.sentences(passages[it], labelled = !labels[it].isNullOrEmpty()) }
        return items + sentences
    }

    private class Forms(
        private val rule: WritingRule
    ) {
        private val done = rule.regexes("done")
        private val reported = rule.regexes("reported")
        private val negations = rule.regexes("negations")
        private val reasons = rule.regexes("reasons")

        /** The indices of the reported-speech passages that end with a colon, and of the text that each introduces. */
        fun reported(passages: List<Passage>): Set<Int> =
            passages.indices
                .filter { index ->
                    val last = passages[index].prose.lastOrNull().orEmpty()
                    COLON_END.containsMatchIn(last) && matches(reported, last)
                }.flatMap { index -> index until end(passages, index) }
                .toSet()

        private fun end(
            passages: List<Passage>,
            index: Int
        ): Int {
            val owner = passages[index]
            val rest = (index + 1 until passages.size)
            return when {
                owner.role == Passage.Role.ITEM -> {
                    rest.firstOrNull { passages[it].role != Passage.Role.ITEM || passages[it].indent <= owner.indent }
                }

                passages.getOrNull(index + 1)?.heading == true -> {
                    null
                }

                else -> {
                    rest.drop(1).firstOrNull { passages[it].role == Passage.Role.TEXT && label(passages[it]) == null }
                }
            } ?: passages.size
        }

        /**
         * The name of the label that [passage] is, when the name matches a form: a heading, or a paragraph or an item
         * with a last line that is in bold or ends with a colon.
         */
        fun label(passage: Passage): String? {
            val last =
                passage.prose
                    .lastOrNull()
                    .orEmpty()
                    .trim()
            val name =
                when {
                    passage.alert -> null
                    passage.heading -> passage.prose.joinToString(" ")
                    passage.role != Passage.Role.TEXT && passage.role != Passage.Role.ITEM -> null
                    BOLD_LINE.matches(last) || COLON_END.containsMatchIn(last) -> passage.sentences.lastOrNull()?.text
                    else -> null
                }
            return name?.let(::plain)?.takeIf(::named)
        }

        /**
         * The indices of the items below the label at [index]: the next items, or, for a label in an item, only its
         * nested items.
         */
        fun below(
            passages: List<Passage>,
            index: Int
        ): List<Int> {
            val owner = passages[index]
            return (index + 1 until passages.size).takeWhile {
                val item = passages[it]
                item.role == Passage.Role.ITEM && (owner.role != Passage.Role.ITEM || item.indent > owner.indent) &&
                    label(item) == null
            }
        }

        /** The findings for the [items] under [owner], or for [owner] itself when it is a heading without items. */
        fun items(
            owner: Passage,
            items: List<Passage>
        ): List<WritingFinding> {
            val label = label(owner).orEmpty()
            return if (items.isEmpty() && owner.heading) {
                listOf(rule.finding(owner, owner.line, quote(label)).copy(reason = matches(reasons, label)))
            } else {
                items.filter { item -> !matches(done, item.lines.joinToString(" ")) }.map { item ->
                    val text = item.lines.joinToString(" ") { it.trim() }
                    rule
                        .finding(item, item.line, "${quote(text)} under ${quote(label)}")
                        .copy(label = owner.line, reason = matches(reasons, text))
                }
            }
        }

        /**
         * The findings for the sentences of [passage] that match a form outside reported speech. The last sentence of a
         * [labelled] passage stays out, because its items give the findings.
         */
        fun sentences(
            passage: Passage,
            labelled: Boolean
        ): List<WritingFinding> {
            val readable = passage.role == Passage.Role.TEXT || passage.role == Passage.Role.ITEM
            if (!readable || passage.alert || CHECKED.containsMatchIn(passage.lines.first())) return emptyList()
            val raw = Prose.sentences(passage.lines, passage.line)
            val own = if (labelled) passage.sentences.dropLast(1) else passage.sentences
            return own.filter { named(it.text) }.map { sentence ->
                rule
                    .finding(passage, sentence.line, quote(raw(raw, sentence)))
                    .copy(reason = matches(reasons, sentence.text))
            }
        }

        private fun named(sentence: String): Boolean {
            val text = EMPHASIS.replace(sentence, Prose.PLACEHOLDER)
            val start = rule.patterns.mapNotNull { it.find(text)?.range?.first }.minOrNull()
            return start != null && !matches(reported, text.substring(0, start)) && !matches(negations, text)
        }

        private fun raw(
            raw: List<Sentence>,
            sentence: Sentence
        ): String =
            raw.firstOrNull { it.line == sentence.line && Prose.clean(it.text) == sentence.text }?.text ?: sentence.text

        private fun matches(
            regexes: List<Regex>,
            text: String
        ): Boolean = regexes.firstOrNull { it.containsMatchIn(text) } != null
    }

    private companion object {
        private val BOLD_LINE = Regex("""\*\*[^*]{1,80}\*\*:?""")
        private val CHECKED = Regex("""^\s*(?:\[[xX]]|~~)""")
        private val COLON_END = Regex(""":[*\s]*$""")
        private val EMPHASIS = Regex("""(?<![*\w])([*_])(?![*_\s])[^*_]+?(?<![\s*_])\1(?![*\w])""")
        private const val MAX_QUOTE = 160

        private fun plain(text: String): String =
            text
                .replace("**", "")
                .trim()
                .removeSuffix(":")
                .trim()

        private fun quote(text: String): String {
            val cut = if (text.length <= MAX_QUOTE) text else text.take(MAX_QUOTE).substringBeforeLast(' ') + " ..."
            return "\"$cut\""
        }
    }
}

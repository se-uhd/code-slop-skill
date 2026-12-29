package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.check.Issue
import de.seuhd.codeslop.cli.util.CommonMark
import org.commonmark.node.Heading
import org.commonmark.node.ListBlock
import org.commonmark.node.Node
import org.commonmark.node.Paragraph
import org.commonmark.node.Text

/**
 * The list items `Status:`, `Target:`, and `Categories:` in section 1 of a review report, which give the status of the
 * review, the target of its plan, and the rule categories that its reviewers held (ADR 027). An item may hold emphasis
 * and code spans. An item that stands twice counts as missing.
 */
class ReportScope private constructor(
    private val items: Map<String, List<Item>>
) {
    private class Item(
        val name: String,
        val value: String,
        val line: Int
    )

    /**
     * The refusals of the report for a review of [target], the base and the target of the plan, whose changed files
     * need the rule categories [needed], each with the line of its item, if the report has one.
     */
    fun problems(
        target: String,
        needed: List<String>
    ): List<Issue> {
        val held = value(CATEGORIES).orEmpty().split(',').map { it.trim() }
        val missing = needed - held.toSet()
        return listOfNotNull(
            problem(STATUS, INCOMPLETE, UNFINISHED).takeIf { value(STATUS) != COMPLETE },
            problem(TARGET, OTHER_TARGET, CHANGED).takeIf { value(TARGET) != target },
            problem(CATEGORIES, MISSING_CATEGORY, "$UNREVIEWED ${missing.joinToString()}")
                .takeIf { missing.isNotEmpty() }
        )
    }

    private fun value(name: String): String? = items[name]?.singleOrNull()?.value

    private fun problem(
        name: String,
        kind: String,
        message: String
    ): Issue = Issue("", items[name]?.last()?.line, message, kind = kind)

    companion object {
        /** The items of the lists in section 1 of the report [markdown], which ends at the next heading. */
        fun ofReport(markdown: String): ReportScope {
            val lines = markdown.lines()
            val section =
                CommonMark
                    .children(CommonMark.blocks(markdown))
                    .dropWhile { !(it is Heading && SECTION.matches((it.firstChild as Text).literal)) }
                    .drop(1)
                    .takeWhile { it !is Heading }
            val nodes = section.filterIsInstance<ListBlock>().flatMap(CommonMark::children)
            return ReportScope(nodes.mapNotNull { item(lines, it) }.groupBy { it.name })
        }

        private fun item(
            lines: List<String>,
            node: Node
        ): Item? {
            val spans = (node.firstChild as? Paragraph)?.sourceSpans.orEmpty()
            val text = spans.joinToString(" ") { lines[it.lineIndex].substring(it.columnIndex) }
            return ITEM.matchEntire(text.replace(MARKUP, ""))?.let {
                Item(it.groupValues[1], it.groupValues[2].lowercase(), spans.first().lineIndex + 1)
            }
        }

        private const val STATUS = "Status"
        private const val TARGET = "Target"
        private const val CATEGORIES = "Categories"
        private const val COMPLETE = "complete"
        private const val INCOMPLETE = "incomplete-report"
        private const val OTHER_TARGET = "report-of-another-target"
        private const val MISSING_CATEGORY = "missing-rule-category"
        private const val UNFINISHED =
            "the review has not ended, or section 1 does not say so in one line \"- Status: complete\""
        private const val CHANGED =
            "section 1 does not give the base and the target of this review in one line " +
                "\"- Target: <base>..<target>\", as show-review-plan prints them. When the code changed after the " +
                "plan, or the base is another one, plan the review again"
        private const val UNREVIEWED =
            "the changed files need reviewers of rule categories that section 1 does not give in one line " +
                "\"- Categories: <rule categories>\":"
        private val SECTION = Regex("""1\.?(?:\s.*)?""")
        private val MARKUP = Regex("[*_`]")
        private val ITEM = Regex("""($STATUS|$TARGET|$CATEGORIES):\s*(.*?)\.?\s*""")
    }
}

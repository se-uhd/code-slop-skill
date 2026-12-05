package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.catalog.Resources

/**
 * The briefs of `references/briefs.md` of the skill `adversarial-review`: one role for each section `## Brief of ...`
 * with a text block. A brief fills a role when it holds the text of the block outside the parts in angle brackets, in
 * the same order, with any text in each part. The text of the first part names the area of a reviewer.
 */
class Briefs(
    markdown: String
) {
    private val templates: Map<String, List<String>> =
        SECTION
            .findAll(markdown)
            .mapNotNull { section ->
                val role = role(section.groupValues[1])
                BLOCK.find(section.groupValues[2])?.let { role to segments(it.groupValues[1]) }
            }.filter { (_, segments) -> segments.isNotEmpty() }
            .toMap()

    /** The roles that [brief] fills, each with the text of the first part, which is the area of a reviewer. */
    fun roles(brief: String): Map<String, String> {
        val text = normalize(brief)
        return templates.mapNotNull { (role, segments) -> fill(text, segments)?.let { role to it } }.toMap()
    }

    private fun fill(
        text: String,
        segments: List<String>
    ): String? {
        var position = 0
        var first: String? = null
        for ((index, segment) in segments.withIndex()) {
            val found = text.indexOf(segment, position)
            if (found < 0) return null
            if (index == 1) first = text.substring(position, found).trim()
            position = found + segment.length
        }
        return first.orEmpty()
    }

    companion object {
        const val REVIEWER = "reviewer"
        const val DISPROVER = "disprover"
        const val VERIFIER = "verifier"

        /** The briefs of the skill in the running jar. */
        fun bundled(): Briefs = Briefs(Resources.bundled().read("skills/adversarial-review/references/briefs.md"))

        private val SECTION = Regex("""(?m)^## Brief of (.+)\n([\s\S]*?)(?=^## |\z)""")
        private val BLOCK = Regex("""```text\n([\s\S]*?)\n```""")
        private val PLACEHOLDER = Regex("""<[^<>]*>""")
        private const val MARK = "\u0000"

        private fun role(heading: String): String {
            val name = heading.trim().lowercase()
            return when {
                "reviewer" in name -> REVIEWER
                "disprov" in name -> DISPROVER
                "verif" in name -> VERIFIER
                else -> name.removePrefix("a ").removePrefix("the ")
            }
        }

        private fun segments(block: String): List<String> {
            var text = block
            while (PLACEHOLDER.containsMatchIn(text)) text = PLACEHOLDER.replace(text, MARK)
            return text.split(MARK).map(::normalize).filter { it.isNotEmpty() }
        }

        private fun normalize(text: String): String = text.replace(Regex("""\s+"""), " ").trim()
    }
}

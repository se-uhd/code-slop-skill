package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.catalog.Resources

/**
 * The briefs in `references/briefs.md` of the `adversarial-review` skill (ADR 016): one role for each section
 * `## Brief of ...` with a text block, and the run line (`## Line of the run`) that `adversarial-review-diff` adds to
 * each brief. A brief fills a role when it contains the text of the block outside the placeholders in angle brackets,
 * in the same order. The areas placeholder gives the areas of a reviewer, and the run line gives the run ID and the
 * range of the review.
 */
class Briefs(
    markdown: String
) {
    /** The run that the run line of a brief names: the run ID, the base or `empty`, and the target. */
    data class Run(
        val id: String,
        val base: String,
        val target: String
    )

    private class Part(
        val placeholder: String?,
        val text: String
    )

    private val templates: Map<String, List<Part>> =
        SECTION
            .findAll(markdown)
            .mapNotNull { section ->
                BLOCK.find(section.groupValues[2])?.let { role(section.groupValues[1]) to parts(it.groupValues[1]) }
            }.filter { (_, parts) -> parts.isNotEmpty() }
            .toMap()

    private val line: Regex? = LINE.find(markdown)?.let { pattern(it.groupValues[1]) }

    /** The roles that [brief] fills, each with the text in its areas placeholder, or an empty text if it has none. */
    fun roles(brief: String): Map<String, String> {
        val text = normalize(brief)
        return templates
            .mapNotNull { (role, parts) ->
                fill(text, parts)?.let { values ->
                    role to
                        values.entries
                            .firstOrNull { it.key.startsWith(AREAS) }
                            ?.value
                            .orEmpty()
                }
            }.toMap()
    }

    /** The run that the run line in [brief] names, or null unless the brief names exactly one run. */
    fun run(brief: String): Run? =
        line
            ?.findAll(normalize(brief))
            ?.map { Run(group(it, RUN), group(it, BASE), group(it, TARGET)) }
            ?.distinct()
            ?.singleOrNull()

    private fun fill(
        text: String,
        parts: List<Part>
    ): Map<String, String>? {
        var position = 0
        val values = linkedMapOf<String, String>()
        for (part in parts) {
            val found = text.indexOf(part.text, position)
            if (found < 0) return null
            part.placeholder?.let { values[it] = text.substring(position, found).trim() }
            position = found + part.text.length
        }
        return values
    }

    companion object {
        const val REVIEWER = "reviewer"
        const val DISPROVER = "disprover"
        const val VERIFIER = "verifier"

        /** The briefs of the skills bundled in the running jar, with the run line of `adversarial-review-diff`. */
        fun bundled(): Briefs {
            val resources = Resources.bundled()
            return Briefs(FILES.joinToString("\n") { resources.read("skills/$it/references/briefs.md") })
        }

        private val FILES = listOf("adversarial-review", "adversarial-review-diff")
        private val SECTION = Regex("""(?m)^## Brief of (.+)\n([\s\S]*?)(?=^## |\z)""")
        private val LINE = Regex("""(?m)^## Line of the run\n[\s\S]*?```text\n([\s\S]*?)\n```""")
        private val BLOCK = Regex("""```text\n([\s\S]*?)\n```""")
        private val PLACEHOLDER = Regex("""<[^<>]*>""")
        private const val AREAS = "<the key and the title of each area"
        private const val RUN = "run"
        private const val BASE = "base"
        private const val TARGET = "target"
        private val GROUPS =
            mapOf(
                "<run id>" to "(?<$RUN>[A-Za-z0-9._:-]+)",
                "<base>" to "(?<$BASE>[0-9a-f]{7,64}|${ReviewRange.EMPTY})",
                "<target>" to "(?<$TARGET>[0-9a-f]{7,64})"
            )

        private fun role(heading: String): String {
            val name = heading.trim().lowercase()
            return when {
                "reviewer" in name -> REVIEWER
                "disprov" in name -> DISPROVER
                "verif" in name -> VERIFIER
                else -> name.removePrefix("a ").removePrefix("the ")
            }
        }

        private fun parts(block: String): List<Part> {
            val parts = mutableListOf<Part>()
            var placeholder: String? = null
            val text = StringBuilder()
            var depth = 0
            var start = 0
            for ((index, char) in block.withIndex()) {
                if (char == '<' && depth == 0) {
                    val literal = normalize(text.toString())
                    if (literal.isNotEmpty()) parts += Part(placeholder, literal).also { placeholder = null }
                    text.clear()
                    start = index
                }
                when {
                    char == '<' -> depth++
                    char == '>' && depth > 0 -> if (--depth == 0) placeholder = block.substring(start, index + 1)
                    depth == 0 -> text.append(char)
                }
            }
            normalize(text.toString()).takeIf { it.isNotEmpty() }?.let { parts += Part(placeholder, it) }
            return parts.map { Part(it.placeholder?.let(::normalize), it.text) }
        }

        private fun pattern(block: String): Regex? {
            val text = normalize(block)
            val placeholders = PLACEHOLDER.findAll(text).map { it.value }.toList()
            if (!placeholders.containsAll(GROUPS.keys)) return null
            val literals = PLACEHOLDER.split(text).map { Regex.escape(it) }
            val groups = placeholders.map { GROUPS[it] ?: """\S+""" }
            return Regex(literals.zip(groups + "") { literal, group -> literal + group }.joinToString(""))
        }

        private fun group(
            match: MatchResult,
            name: String
        ): String = checkNotNull(match.groups[name]).value

        private fun normalize(text: String): String = text.replace(Regex("""\s+"""), " ").trim()
    }
}

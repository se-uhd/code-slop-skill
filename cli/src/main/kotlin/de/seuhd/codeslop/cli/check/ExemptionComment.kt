package de.seuhd.codeslop.cli.check

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Syntax

/**
 * The exemption comments of a repository: `code-slop: allow <key>[,<key>...] <reason>` exempts its line from the rules
 * with these keys, and `code-slop: allow-file <key> <reason>` the whole file (ADR 005). An exemption comment needs
 * known rule keys and a reason of at least two words. It starts the text of the line, or, after `[exemptions] after`,
 * follows one of these patterns, so that the comment keeps a form that the comment rules allow, such as
 * `// ADR-024 code-slop: allow skip-without-reason <reason>`. The marker `code-slop: follows` takes the same place.
 */
class ExemptionComment(
    private val after: List<Regex>,
    private val knownRules: Set<String>
) {
    /** What a comment line holds after its [prefix], the text before `code-slop:`. */
    sealed interface Directive {
        val prefix: String
    }

    /** A valid exemption from [rules], for the whole file with [file]. */
    data class Allow(
        override val prefix: String,
        val file: Boolean,
        val rules: Set<String>,
        val reason: String
    ) : Directive

    /** A marker `code-slop: follows <path>#<function>` in a valid place. */
    data class Follows(
        override val prefix: String
    ) : Directive

    /** An exemption comment that exempts nothing, with the [message] that says why. */
    data class Invalid(
        override val prefix: String,
        val message: String
    ) : Directive

    /** The directive of [line], the text of a comment line without its marker, or null when it has none. */
    fun parse(line: String): Directive? {
        val at = line.indexOf(MARK)
        val match = if (at < 0) null else DIRECTIVE.matchEntire(line.substring(at).trimEnd())
        val prefix = line.substring(0, maxOf(at, 0))
        val (kind, rest) = match?.destructured ?: return null
        return when {
            !placed(prefix) -> Invalid(prefix, misplaced())
            kind == "follows" -> if (FOLLOWS.containsMatchIn(rest)) Follows(prefix) else null
            else -> allow(prefix, kind == "allow-file", rest)
        }
    }

    /**
     * The directives of [comment], a comment with its markers, by the index of their line in the comment. The markers
     * are those of [syntax], such as `//` and the block comments of a language with C-like comments.
     */
    fun find(
        comment: String,
        syntax: Syntax
    ): List<IndexedValue<Directive>> {
        val marker = markers(syntax)
        return comment
            .split('\n')
            .withIndex()
            .mapNotNull { (index, line) -> parse(marker.replaceFirst(line, ""))?.let { IndexedValue(index, it) } }
    }

    /** The directives in the comments of [file], each with its line, counted from 1. */
    fun directives(file: SourceFile): List<Pair<Int, Directive>> =
        file.comments.flatMap { span ->
            find(file.text.substring(span.range), file.language.syntax).map { (index, directive) ->
                file.lineOf(span.start) + index to directive
            }
        }

    private val example: String =
        after
            .firstOrNull()
            ?.pattern
            ?.let(::example)
            .orEmpty()

    /**
     * The exemption comment for [rule] without the comment marker, in the form of `[exemptions] after`, such as
     * `ADR-NNN code-slop: allow fixed-sleep <reason>`.
     */
    fun directive(rule: String = "<key>"): String = "${example}code-slop: allow $rule <reason>"

    private fun placed(prefix: String): Boolean =
        if (after.isEmpty()) prefix.isBlank() else after.any { it.matchEntire(prefix) != null }

    private fun misplaced(): String =
        if (after.isEmpty()) {
            "An exemption comment starts its line: ${directive()}."
        } else {
            "An exemption comment follows a form of [exemptions] after in code-slop.toml, as in '${directive()}'."
        }

    private fun allow(
        prefix: String,
        file: Boolean,
        rest: String
    ): Directive {
        val names = NAMES.find(rest)
        val rules =
            names
                ?.value
                ?.split(',')
                ?.map { it.trim() }
                ?.toSet()
                .orEmpty()
        val reason =
            rest
                .substring(names?.range?.last?.plus(1) ?: 0)
                .trim()
                .removeSuffix("*/")
                .removeSuffix("*)")
                .trim()
        val unknown = rules - knownRules
        return when {
            rules.isEmpty() -> Invalid(prefix, "The exemption comment names no rule: code-slop: allow <key> <reason>.")
            unknown.isNotEmpty() -> Invalid(prefix, "The exemption comment names an unknown rule: $unknown.")
            WORD.findAll(reason).count() < MIN_REASON_WORDS -> Invalid(prefix, NO_REASON)
            else -> Allow(prefix, file, rules, reason)
        }
    }

    companion object {
        private const val MARK = "code-slop:"
        private const val SHELL_COMMENT = "#"
        private const val MIN_REASON_WORDS = 2
        private const val NO_REASON = "The exemption comment needs a reason: code-slop: allow <key> <reason>."
        private val DIRECTIVE = Regex("""code-slop:\s*(allow-file|allow|follows)\b\s*(.*)""")

        // ADR-005 a name is a key, or a word of letters and digits such as I5, which no rule has. The reason starts
        // after the last name, because a word after a name without a comma is no name.
        private const val NAME = """(?:[a-z]+(?:-[a-z]+)+|[A-Za-z]+\d+[a-z]?)"""
        private val NAMES = Regex("""^$NAME(?:\s*,\s*$NAME)*""")
        private val FOLLOWS = Regex("""^\S+#\S""")
        private val WORD = Regex("[A-Za-z]{2,}")

        private fun example(pattern: String): String =
            pattern
                .replace(Regex("""\\d\{(\d+)}""")) { "N".repeat(it.groupValues[1].toInt()) }
                .replace("\\d+", "N")
                .replace("\\S+", "<link>")
                .replace("s?", "s")
                .replace("\\", "")

        private fun markers(syntax: Syntax): Regex {
            val lines = if (syntax is Syntax.CLike) syntax.lineComments else listOf(SHELL_COMMENT)
            val open = (syntax as? Syntax.CLike)?.blockComment?.first
            val long = if ((syntax as? Syntax.CLike)?.longBrackets == true) """(?:\[=*\[)?""" else ""
            // ADR-005 a marker counts repeated, as in a doc comment, and a block comment continues with its last mark
            val alternatives =
                lines.map { repeated(it) + long } +
                    listOfNotNull(open?.let(::repeated), open?.let { literal(it.last().toString()) + "+" })
            return Regex("""^\s*(?:${alternatives.joinToString("|")})?\s*""")
        }

        private fun repeated(marker: String): String = literal(marker) + literal(marker.last().toString()) + "*"

        private fun literal(text: String): String =
            text.toCharArray().joinToString("") { if (it.isLetterOrDigit()) "$it" else "\\$it" }

        /** The exemption comments of the repository with [config] and the known rule keys [knownRules]. */
        fun from(
            config: Config,
            knownRules: Set<String>
        ): ExemptionComment = ExemptionComment(config.strings("exemptions.after").orEmpty().map(::Regex), knownRules)
    }
}

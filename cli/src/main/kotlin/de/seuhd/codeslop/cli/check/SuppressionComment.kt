package de.seuhd.codeslop.cli.check

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Syntax

/**
 * The suppression comments of a repository: `code-slop: allow <rule ID>[,<rule ID>...] <reason>` exempts its line from
 * the rules with these rule IDs, and `code-slop: allow-file <rule ID> <reason>` the whole file (ADR 005). A suppression
 * comment needs known rule IDs on its first line and a reason, which can continue on the next lines of the comment. It
 * starts the text of its line, or follows a pattern of `[suppressions] after` when that is set, as in
 * `// ADR-024 code-slop: allow neverfail-test <reason>`.
 */
class SuppressionComment(
    private val after: List<Regex>,
    private val knownRules: Set<String>,
    private val source: String? = null
) {
    /** What a comment line holds after its [prefix], the text before `code-slop:`. */
    sealed interface Directive {
        val prefix: String
    }

    /** A valid suppression comment for [rules], for the whole file when [file] is true. */
    data class Allow(
        override val prefix: String,
        val file: Boolean,
        val rules: Set<String>,
        val reason: String
    ) : Directive

    /** A suppression comment that exempts nothing, with the [kind] of its row and the [message] with the reason. */
    data class Invalid(
        override val prefix: String,
        val message: String,
        val kind: String
    ) : Directive

    /** A [directive] on the lines [first] to [last], counted in the comment or in the file. */
    data class Found(
        val first: Int,
        val last: Int,
        val directive: Directive
    )

    /** The directive of [line], the text of a comment line without its marker, or null when it has none. */
    fun parse(line: String): Directive? = parse(line, emptyList())

    /**
     * The directives of [lines], the lines of one comment without their markers. A suppression comment continues on the
     * next lines, up to three lines in all, and stops at an empty line or a line with another directive. With
     * [afterCode], code precedes the comment, so a suppression comment on its first line does not continue.
     */
    fun read(
        lines: List<String>,
        afterCode: Boolean = false
    ): List<Found> {
        val found = mutableListOf<Found>()
        var first = 0
        while (first < lines.size) {
            var last = first
            val continues = (first > 0 || !afterCode) && split(lines[first])?.second?.startsWith("allow") == true
            val end = minOf(lines.size, first + MAX_LINES) - 1
            while (continues && last < end && continuation(lines[last + 1])) last++
            parse(lines[first], lines.subList(first + 1, last + 1))?.let { found += Found(first, last, it) }
            first = last + 1
        }
        return found
    }

    /**
     * The directives of [comment], a comment with its markers, by the index of their lines in the comment. The markers
     * are those of [syntax], such as `//` and the block comments of a language with C-like comments.
     */
    fun find(
        comment: String,
        syntax: Syntax,
        afterCode: Boolean = false
    ): List<Found> {
        val marker = markers(syntax)
        val close = (syntax as? Syntax.CLike)?.blockDelimiters(comment)?.second
        val body = if (close == null) comment else comment.removeSuffix(close)
        return read(body.split('\n').map { marker.replaceFirst(it, "") }, afterCode)
    }

    /**
     * The directives in the comments of [file], each with its first and last line, counted from 1. Line comments on
     * consecutive lines without code before them are one comment.
     */
    fun directives(file: SourceFile): List<Found> =
        comments(file).flatMap { comment ->
            find(comment.text, file.language.syntax, comment.afterCode).map {
                it.copy(first = comment.line + it.first, last = comment.line + it.last)
            }
        }

    private class Comment(
        val line: Int,
        val text: String,
        val afterCode: Boolean,
        val end: Int
    )

    private fun comments(file: SourceFile): List<Comment> {
        val comments = mutableListOf<Comment>()
        for (span in file.comments) {
            val raw = file.text.substring(span.range)
            val line = file.lineOf(span.start)
            val afterCode = file.text.substring(file.startOf(line), span.start).isNotBlank()
            val own = !afterCode && (file.language.syntax as? Syntax.CLike)?.blockDelimiters(raw) == null
            val end = if (own) file.lineOf(maxOf(span.start, span.end - 1)) else -1
            val last = comments.lastOrNull()
            comments +=
                if (own && last != null && last.end == line - 1) {
                    comments.removeLast()
                    Comment(last.line, last.text + "\n" + raw, afterCode = false, end = end)
                } else {
                    Comment(line, raw, afterCode, end)
                }
        }
        return comments
    }

    private val example: String =
        after.firstNotNullOfOrNull { example(it.pattern) } ?: after.firstOrNull()?.let { "<${it.pattern}>" }.orEmpty()

    /**
     * The suppression comment for [rule] without the comment marker, in the form of `[suppressions] after`, such as
     * `ADR-NNN code-slop: allow fixed-wait <reason>`.
     */
    fun directive(rule: String = "<rule ID>"): String = "${example}code-slop: allow $rule <reason>"

    private fun parse(
        line: String,
        more: List<String>
    ): Directive? {
        val [prefix, kind, rest] = split(line) ?: return null
        return if (placed(prefix)) {
            allow(prefix, kind == "allow-file", rest, more)
        } else {
            Invalid(prefix, misplaced, MISPLACED)
        }
    }

    private fun split(line: String): Triple<String, String, String>? {
        val at = line.indexOf(MARK)
        val match = if (at < 0) null else DIRECTIVE.matchEntire(line.substring(at).trimEnd())
        return match?.let { Triple(line.substring(0, at), it.groupValues[1], it.groupValues[2]) }
    }

    private fun continuation(line: String): Boolean = line.isNotBlank() && split(line) == null

    private fun placed(prefix: String): Boolean =
        if (after.isEmpty()) prefix.isBlank() else after.any { it.matchEntire(prefix) != null }

    private val misplaced: String by lazy {
        if (after.isEmpty()) {
            "A suppression comment must start its line: ${directive()}."
        } else {
            val of = source?.let { " of $it" }.orEmpty()
            "A suppression comment must follow a pattern of [suppressions] after$of: '${directive()}'."
        }
    }

    private fun allow(
        prefix: String,
        file: Boolean,
        rest: String,
        more: List<String>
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
            (listOf(rest.substring(names?.range?.last?.plus(1) ?: 0)) + more)
                .joinToString(" ") { it.trim() }
                .trim()
                .removeSuffix("*/")
                .removeSuffix("*)")
                .trim()
        val unknown = rules - knownRules
        return when {
            rules.isEmpty() -> Invalid(prefix, NO_RULE, WITHOUT_RULE_ID)
            unknown.isNotEmpty() -> Invalid(prefix, "The suppression comment names an unknown rule: $unknown.", UNKNOWN)
            !Reasons.given(reason) -> Invalid(prefix, NO_REASON, WITHOUT_REASON)
            else -> Allow(prefix, file, rules, reason)
        }
    }

    companion object {
        private const val MARK = "code-slop:"
        private const val SHELL_COMMENT = "#"

        // ADR-005 a suppression comment has up to three lines
        private const val MAX_LINES = 3
        private const val NO_RULE = "The suppression comment does not name a rule: code-slop: allow <rule ID> <reason>."
        private const val NO_REASON = "The suppression comment needs a reason: code-slop: allow <rule ID> <reason>."
        private const val MISPLACED = "misplaced-suppression-comment"
        private const val WITHOUT_RULE_ID = "suppression-comment-without-rule-id"
        private const val UNKNOWN = "suppression-comment-with-unknown-rule-id"
        private const val WITHOUT_REASON = "suppression-comment-without-reason"
        private val DIRECTIVE = Regex("""code-slop:\s*(allow-file|allow)\b\s*(.*)""")

        // ADR-005 a name is a key, or a word of letters and digits such as I5, which no rule has. The reason starts
        // after the last name, because a word that follows a name without a comma is not a name.
        private const val NAME = """(?:[a-z]+(?:-[a-z]+)+|[A-Za-z]+\d+[a-z]?)"""
        private val NAMES = Regex("""^$NAME(?:\s*,\s*$NAME)*""")

        private val TOKEN = Regex("""(?s)(\\.|.)(?:\{(\d+)}|([?*+]))?""")
        private const val SYNTAX = "()[]{}|^$.?*+\\"

        private fun example(pattern: String): String? {
            val example = StringBuilder()
            for (token in TOKEN.findAll(pattern)) {
                val [atom, count, quantifier] = token.destructured
                val text =
                    when {
                        atom == "\\S" && quantifier == "+" -> "<link>"
                        atom == "\\d" -> "N"
                        atom == "\\s" -> " "
                        atom.length == 1 && atom !in SYNTAX -> atom
                        atom.length == 2 && !atom[1].isLetterOrDigit() -> atom.substring(1)
                        else -> return null
                    }
                example.append(text.repeat(count.toIntOrNull() ?: if (quantifier == "*") 0 else 1))
            }
            return example.toString()
        }

        private fun markers(syntax: Syntax): Regex {
            val lines = if (syntax is Syntax.CLike) syntax.lineComments else listOf(SHELL_COMMENT)
            val open = (syntax as? Syntax.CLike)?.blockComment?.first
            val long = if ((syntax as? Syntax.CLike)?.longBrackets == true) """(?:\[=*\[)?""" else ""
            // ADR-005 a suppression comment can stand in a doc comment, whose marker repeats, as in ///, or in a block
            // comment, whose next lines start with the last character of its opening marker, as in *
            val alternatives =
                lines.map { repeated(it) + long } +
                    listOfNotNull(open?.let(::repeated), open?.let { literal(it.last().toString()) + "+" })
            return Regex("""^\s*(?:${alternatives.joinToString("|")})?\s*""")
        }

        private fun repeated(marker: String): String = literal(marker) + literal(marker.last().toString()) + "*"

        private fun literal(text: String): String =
            text.toCharArray().joinToString("") { if (it.isLetterOrDigit()) "$it" else "\\$it" }

        /** Reads `[suppressions] after` from [config], with the known rule IDs [knownRules]. */
        fun from(
            config: Config,
            knownRules: Set<String>
        ): SuppressionComment =
            SuppressionComment(config.strings("suppressions.after").orEmpty().map(::Regex), knownRules, config.name)
    }
}

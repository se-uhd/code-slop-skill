package de.seuhd.codeslop.cli.tests.detectors.kotlin

import de.seuhd.codeslop.cli.lang.DeclaredFunction
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Tokens
import de.seuhd.codeslop.cli.lang.enclosing
import de.seuhd.codeslop.cli.lang.qualified
import de.seuhd.codeslop.cli.lang.statementEnd
import de.seuhd.codeslop.cli.lang.word

internal data class Member(
    val name: String,
    val index: Int,
    val type: String?,
    val annotations: Set<String>,
    val initializer: IntRange?
)

internal class KotlinClass(
    val file: SourceFile,
    val name: String,
    val keyword: Int,
    private val open: Int?,
    /** The superclass name as written in the class header, such as `AbstractSystemTest`, or null. */
    val superclass: String?,
    val parameters: List<Member>
) {
    private val tokens = file.tokens

    /** The tokens of the body inside its braces, or an empty range without a body. */
    val body: IntRange = open?.let { (it + 1) until tokens.partner(it) } ?: IntRange.EMPTY

    /** The tokens of the annotations and the modifiers before `class`. */
    val head: IntRange = KotlinIndex.declarationStart(tokens, keyword) until keyword

    /** The simple names of the class annotations. */
    val annotations: Set<String> by lazy { KotlinIndex.annotationsBefore(file, keyword) }

    /** The KDoc right above the class, or null. */
    val kdoc: String? by lazy { kdoc(file, head.first) }

    /** The properties declared directly in the body, not in its functions or nested classes. */
    val properties: List<Member> by lazy {
        body.filter { tokens.isWord(it, "val", "var") && tokens.word(it + 1) != null && direct(it) }.map { keyword ->
            val name = keyword + 1
            val end = tokens.statementEnd(keyword)
            val assigned = (name + 1..end).firstOrNull { tokens.isSymbol(it, "=") || tokens.isWord(it, "by") }
            Member(
                tokens[name].text,
                name,
                type(tokens, name),
                KotlinIndex.annotationsBefore(file, keyword),
                assigned?.let { (it + 1)..end }
            )
        }
    }

    /** The functions declared directly in the body, not in its nested classes. */
    val functions: List<DeclaredFunction> by lazy {
        functions(file).filter { function -> tokens.indexAt(function.offset).let { it in body && direct(it) } }
    }

    private fun direct(index: Int): Boolean = tokens.enclosing(index) == open

    /** Whether the token at [index] is inside the body. */
    operator fun contains(index: Int): Boolean = index in body

    companion object {
        private val CONSTRUCTOR = setOf("constructor", "public", "internal", "private", "protected")

        /** The classes in [file], in source order. */
        fun of(file: SourceFile): List<KotlinClass> {
            val tokens = file.tokens
            return tokens.indices
                .filter { tokens.isWord(it, "class") && !tokens.isSymbol(it - 1, "::") && tokens.word(it + 1) != null }
                .map { header(file, it) }
        }

        /**
         * The named functions with a body in [file], in source order, including a function with a name in backticks,
         * which the pattern of the language adapter does not match.
         */
        fun functions(file: SourceFile): List<DeclaredFunction> {
            val tokens = file.tokens
            return tokens.indices.filter { tokens.isWord(it, "fun") }.mapNotNull { keyword ->
                val start = if (tokens.isSymbol(keyword + 1, "<")) angleEnd(tokens, keyword + 1) + 1 else keyword + 1
                val name = tokens.qualified(start).lastOrNull()?.takeIf { tokens.isSymbol(it + 1, "(") }
                name?.let { found ->
                    body(tokens, tokens.partner(found + 1))?.let {
                        DeclaredFunction(tokens[found].text, tokens[found].start, it)
                    }
                }
            }
        }

        private fun body(
            tokens: Tokens,
            close: Int
        ): IntRange? {
            val start =
                (close + 1 until tokens.size).takeIf { close >= 0 }?.firstOrNull { index ->
                    tokens.isSymbol(index, "{") || tokens.isSymbol(index, "=") ||
                        tokens.line(index) != tokens.line(close)
                }
            return when {
                start == null -> {
                    null
                }

                tokens.isSymbol(start, "{") && tokens.partner(start) > start -> {
                    tokens[start].start until tokens[tokens.partner(start)].end
                }

                tokens.isSymbol(start, "=") && start + 1 < tokens.size -> {
                    tokens[start + 1].start until tokens[tokens.statementEnd(start + 1)].end
                }

                else -> {
                    null
                }
            }
        }

        /** The KDoc that ends right before the token at [start], with nothing but blanks between, or null. */
        fun kdoc(
            file: SourceFile,
            start: Int
        ): String? {
            val offset = file.tokens.getOrNull(start)?.start ?: return null
            val comment = file.comments.lastOrNull { it.end <= offset }
            return comment?.let { file.text.substring(it.start, it.end) }?.takeIf {
                it.startsWith("/**") && file.text.substring(comment.end, offset).isBlank()
            }
        }

        private fun header(
            file: SourceFile,
            keyword: Int
        ): KotlinClass {
            val tokens = file.tokens
            var index = keyword + 2
            if (tokens.isSymbol(index, "<")) index = angleEnd(tokens, index) + 1
            while (tokens.isSymbol(index, "@") || tokens.word(index) in CONSTRUCTOR) index = skip(tokens, index)
            val parameters = if (tokens.isSymbol(index, "(")) parameters(file, index) else emptyList()
            if (tokens.isSymbol(index, "(")) index = tokens.partner(index) + 1
            val (superclass, end) = if (tokens.isSymbol(index, ":")) supertypes(tokens, index + 1) else null to index
            val open = end.takeIf { tokens.isSymbol(it, "{") && tokens.partner(it) > it }
            return KotlinClass(file, tokens[keyword + 1].text, keyword, open, superclass, parameters)
        }

        private fun supertypes(
            tokens: Tokens,
            first: Int
        ): Pair<String?, Int> {
            var superclass: String? = null
            var index = first
            do {
                val name = tokens.qualified(index)
                var next = (name.lastOrNull() ?: index) + 1
                if (tokens.isSymbol(next, "<")) next = angleEnd(tokens, next) + 1
                if (tokens.isSymbol(next, "(") && superclass == null && name.isNotEmpty()) {
                    superclass = name.joinToString(".") { tokens[it].text }
                    next = tokens.partner(next) + 1
                }
                val more = tokens.isSymbol(next, ",") && next > index
                index = if (more) next + 1 else next
            } while (more)
            return superclass to index
        }

        private fun parameters(
            file: SourceFile,
            open: Int
        ): List<Member> {
            val tokens = file.tokens
            return tokens.arguments(open).mapNotNull { range ->
                val colon = range.firstOrNull { tokens.isSymbol(it, ":") && tokens.enclosing(it) == open }
                val name = colon?.minus(1)?.takeIf { tokens.word(it) != null }
                name?.let {
                    val annotations =
                        (range.first until it)
                            .filter { index -> tokens.isSymbol(index - 1, "@") && tokens.word(index) != null }
                            .map { index -> file.imports.resolve(tokens[index].text).substringAfterLast('.') }
                            .toSet()
                    Member(tokens[it].text, it, type(tokens, it), annotations, null)
                }
            }
        }

        private fun type(
            tokens: Tokens,
            name: Int
        ): String? =
            if (tokens.isSymbol(name + 1, ":")) {
                tokens.qualified(name + 2).joinToString(".") { tokens[it].text }.ifEmpty { null }
            } else {
                null
            }

        private fun skip(
            tokens: Tokens,
            index: Int
        ): Int {
            if (!tokens.isSymbol(index, "@")) return index + 1
            val name = tokens.qualified(index + 1).lastOrNull() ?: index
            return if (tokens.isSymbol(name + 1, "(")) tokens.partner(name + 1) + 1 else name + 1
        }

        private fun angleEnd(
            tokens: Tokens,
            open: Int
        ): Int {
            var depth = 0
            var index = open
            while (index < tokens.size) {
                if (tokens.isSymbol(index, "<")) depth++
                if (tokens.isSymbol(index, ">") && --depth == 0) break
                index++
            }
            return index
        }
    }
}

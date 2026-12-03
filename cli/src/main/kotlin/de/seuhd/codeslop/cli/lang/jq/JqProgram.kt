package de.seuhd.codeslop.cli.lang.jq

import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Token
import de.seuhd.codeslop.cli.lang.Tokens
import de.seuhd.codeslop.cli.lang.enclosing

/**
 * A program of jq, a module or the filter of a call: the directives `module`, `import`, and `include`, the definitions
 * with `def` after them, and the main expression. [offset] is the offset of its first character in the file that holds
 * it, such as the shell script that passes the filter to jq.
 */
class JqProgram(
    val file: SourceFile,
    val offset: Int = 0
) {
    /** A module that the program loads: its [path], such as `mac-report`, and the [alias] of `import`, or null. */
    data class Load(
        val path: String,
        val alias: String?
    )

    /** A name that the program calls, with the [alias] of an imported module, at [offset] in the file around it. */
    data class Call(
        val name: String,
        val alias: String?,
        val offset: Int
    )

    private val tokens: Tokens = file.tokens
    private val syntax = JqSyntax(tokens)
    private val directives: List<IntRange> = directives()
    private val start = directives.lastOrNull()?.last?.plus(1) ?: 0
    private val definitions: List<IntRange> = definitions()

    /** The modules that `import` and `include` load, but not the data that `import ... as $name` reads. */
    val loads: List<Load> =
        directives.mapNotNull { directive ->
            val path = tokens.getOrNull(directive.first + 1)?.takeIf { it.kind == Token.Kind.STRING }?.text
            val alias = tokens.getOrNull(directive.first + 3)?.text
            when {
                path == null -> null
                tokens.isWord(directive.first, INCLUDE) -> Load(path, null)
                tokens.isWord(directive.first, IMPORT) && alias?.startsWith("$") == false -> Load(path, alias)
                else -> null
            }
        }

    /** The names of the definitions before the main expression, which a module offers to the programs that load it. */
    val names: List<String> = definitions.mapNotNull { tokens.getOrNull(it.first + 1)?.text }

    /**
     * The names that the program calls after its directives, such as `report` in `.x | report` and `name` in
     * `alias::name`. A field, an object key, a format such as `@csv`, a variable, and a defined name are none.
     */
    val calls: List<Call> by lazy { (start until tokens.size).filter(::called).map(::call) }

    /**
     * The tokens of the expression that gives the last output: the last stage of the main expression after each pipe
     * and comma outside brackets, `if ... end`, and definitions, without its own definitions and outer parentheses.
     */
    val result: IntRange by lazy {
        val main = (definitions.lastOrNull()?.last ?: (start - 1)) + 1
        syntax.inner(syntax.lastStage(main until tokens.size))
    }

    /**
     * Whether the last output compares an expression with itself by `==`, `<=`, or `>=`, which is always true, such as
     * `$x == $x`. An expression that reads an input or the clock, such as `input == input`, does not count.
     */
    val comparesWithItself: Boolean by lazy {
        val top = syntax.topLevel(result)
        val operator = top.singleOrNull { tokens[it].kind == Token.Kind.SYMBOL && tokens[it].text in HOLDING }
        val lower = top.any { tokens[it].text in LOWER || (tokens.isSymbol(it, "/") && syntax.followedBy(it, "/")) }
        val left = operator?.let { result.first until it } ?: IntRange.EMPTY
        val right = operator?.let { (it + 1)..result.last } ?: IntRange.EMPTY
        val same = left.map { tokens[it].kind to tokens[it].text } == right.map { tokens[it].kind to tokens[it].text }
        operator != null && !lower && !left.isEmpty() && same && left.none { tokens.isWord(it, *CHANGING) }
    }

    private fun directives(): List<IntRange> {
        val found = mutableListOf<IntRange>()
        var index = 0
        while (tokens.isWord(index, MODULE, IMPORT, INCLUDE)) {
            val end = syntax.end(index + 1, tokens.size - 1)
            found += index..end
            index = end + 1
        }
        return found
    }

    private fun definitions(): List<IntRange> {
        val found = mutableListOf<IntRange>()
        var index = start
        while (tokens.isWord(index, JqSyntax.DEF)) {
            val end = syntax.definitionEnd(index, tokens.size - 1)
            found += index..end
            index = end + 1
        }
        return found
    }

    private fun called(index: Int): Boolean {
        val token = tokens[index]
        val previous = tokens.getOrNull(index - 1)
        val field = previous?.text in AFTER_NAME && previous?.end == token.start
        val named = token.kind == Token.Kind.WORD && !token.text.startsWith("$") && token.text !in KEYWORDS
        val defined = previous?.isWord(JqSyntax.DEF) == true
        return named && !field && !defined && !tokens.isSymbol(index + 1, "::") && !key(index)
    }

    private fun call(index: Int): Call {
        val alias = if (tokens.isSymbol(index - 1, "::")) tokens.getOrNull(index - 2)?.text else null
        return Call(tokens[index].text, alias, offset + tokens[index].start)
    }

    private fun key(index: Int): Boolean {
        val before = tokens.getOrNull(index - 1)?.text
        val after = tokens.getOrNull(index + 1)?.text
        val brace = tokens.enclosing(index)?.let { tokens.isSymbol(it, "{") } == true
        return brace && before in KEY_BEFORE && after in KEY_AFTER
    }

    private companion object {
        private const val MODULE = "module"
        private const val IMPORT = "import"
        private const val INCLUDE = "include"
        private val AFTER_NAME = setOf(".", "@", "?.")
        private val KEY_BEFORE = setOf("{", ",")
        private val KEY_AFTER = setOf(":", ",", "}")
        private val HOLDING = setOf("==", "<=", ">=")
        private val LOWER = setOf("=", "+=", "-=", "*=", "/=", "%=", "and", "or")
        private val CHANGING = arrayOf("input", "inputs", "now", "input_line_number")
        private val KEYWORDS =
            setOf(
                "def",
                "if",
                "then",
                "elif",
                "else",
                "end",
                "as",
                "reduce",
                "foreach",
                "try",
                "catch",
                "label",
                "break",
                "import",
                "include",
                "module",
                "and",
                "or",
                "__loc__"
            )
    }
}

internal class JqSyntax(
    private val tokens: Tokens
) {
    fun groupEnd(
        index: Int,
        limit: Int
    ): Int {
        val partner = tokens.partner(index)
        return when {
            tokens[index].text in OPENING && partner > index -> minOf(partner, limit)
            tokens.isWord(index, IF) -> ifEnd(index, limit)
            tokens.isWord(index, DEF) -> definitionEnd(index, limit)
            else -> index
        }
    }

    private fun ifEnd(
        start: Int,
        limit: Int
    ): Int {
        var index = start + 1
        while (index <= limit && !tokens.isWord(index, END)) index = groupEnd(index, limit) + 1
        return minOf(index, limit)
    }

    fun definitionEnd(
        def: Int,
        limit: Int
    ): Int {
        val colon = (def + 1..limit).firstOrNull { tokens.isSymbol(it, ":") } ?: return limit
        return end(colon + 1, limit)
    }

    fun end(
        from: Int,
        limit: Int
    ): Int {
        var index = from
        while (index <= limit && !tokens.isSymbol(index, ";")) index = groupEnd(index, limit) + 1
        return minOf(index, limit)
    }

    fun topLevel(range: IntRange): List<Int> {
        val found = mutableListOf<Int>()
        var index = range.first
        while (index <= range.last) {
            found += index
            index = groupEnd(index, range.last) + 1
        }
        return found
    }

    fun lastStage(range: IntRange): IntRange {
        val stage = last(range) { tokens.isSymbol(it, "|") && !followedBy(it, "=") }
        return last(stage) { tokens.isSymbol(it, ",") }
    }

    private fun last(
        range: IntRange,
        separator: (Int) -> Boolean
    ): IntRange {
        val split = topLevel(range).lastOrNull(separator) ?: return range
        return (split + 1)..range.last
    }

    fun inner(range: IntRange): IntRange {
        var inner = range
        while (inner.first <= inner.last && tokens.isWord(inner.first, DEF)) {
            inner = (definitionEnd(inner.first, inner.last) + 1)..inner.last
        }
        while (!inner.isEmpty() && tokens.isSymbol(inner.first, "(") && tokens.partner(inner.first) == inner.last) {
            inner = (inner.first + 1) until inner.last
        }
        return inner
    }

    fun followedBy(
        index: Int,
        text: String
    ): Boolean {
        val next = tokens.getOrNull(index + 1)
        return next?.kind == Token.Kind.SYMBOL && next.text.startsWith(text) && next.start == tokens[index].end
    }

    companion object {
        const val DEF = "def"
        private const val IF = "if"
        private const val END = "end"
        private val OPENING = setOf("(", "[", "{")
    }
}

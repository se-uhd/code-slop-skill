package de.seuhd.codeslop.cli.lang

/**
 * A chain of names, calls, and member accesses that starts at a name, such as `assertThat(x).describedAs("y")` or
 * `it.only.each([1])("t", f)`. Each [Link] is one name with its calls in parentheses and its trailing lambda in
 * braces. A line break before `.` continues the chain, and a line break before a bracket ends it.
 */
class Chain(
    val tokens: Tokens,
    val links: List<Link>,
    /** The index of the last token of the chain. */
    val end: Int
) {
    /**
     * One name of a chain. [calls] holds the index of the opening parenthesis of each call, [typeArguments] the range
     * of the type arguments in angle brackets, and [lambda] the index of the opening brace of a trailing lambda.
     */
    data class Link(
        val name: String,
        val index: Int,
        val typeArguments: IntRange?,
        val calls: List<Int>,
        val lambda: Int?
    ) {
        val called: Boolean get() = calls.isNotEmpty() || lambda != null
    }

    val start: Int get() = links.first().index

    /** The names of the links, joined with dots, such as `it.only.each`. */
    val name: String get() = links.joinToString(".") { it.name }

    /** The arguments of the first call of [link]. */
    fun arguments(link: Link): List<IntRange> =
        link.calls
            .firstOrNull()
            ?.let { tokens.arguments(it) }
            .orEmpty()

    companion object {
        /** The chain that starts at the word at [start], or null when no word is there. */
        fun at(
            tokens: Tokens,
            start: Int
        ): Chain? {
            if (tokens.getOrNull(start)?.kind != Token.Kind.WORD) return null
            val lambdas = tokens.file.language.id in TRAILING_LAMBDAS
            val links = mutableListOf<Link>()
            var index = start
            while (true) {
                val link = link(tokens, index, lambdas)
                links += link
                index = next(tokens, link)
                while ((tokens.isSymbol(index, "!!") || tokens.isSymbol(index, "!")) && sameLine(tokens, index)) index++
                if (tokens.isSymbol(index, "[") && sameLine(tokens, index)) index = tokens.partner(index) + 1
                val dot = tokens.isSymbol(index, ".") || tokens.isSymbol(index, "?.")
                if (index <= 0 || !dot || tokens.getOrNull(index + 1)?.kind != Token.Kind.WORD) break
                index++
            }
            return Chain(tokens, links, maxOf(index - 1, start))
        }

        /** Whether the word at [index] starts a chain: no `.` or `?.` comes before it. */
        fun starts(
            tokens: Tokens,
            index: Int
        ): Boolean = !tokens.isSymbol(index - 1, ".") && !tokens.isSymbol(index - 1, "?.")

        private fun link(
            tokens: Tokens,
            nameIndex: Int,
            lambdas: Boolean
        ): Link {
            var index = nameIndex + 1
            val typeArguments = typeArguments(tokens, index)
            if (typeArguments != null) index = typeArguments.last + 2
            val calls = mutableListOf<Int>()
            var lambda: Int? = null
            while (sameLine(tokens, index) && tokens.partner(index) > index) {
                when {
                    tokens.isSymbol(index, "(") -> calls += index
                    tokens.isSymbol(index, "{") && lambdas && lambda == null -> lambda = index
                    else -> break
                }
                index = tokens.partner(index) + 1
            }
            return Link(tokens[nameIndex].text, nameIndex, typeArguments, calls, lambda)
        }

        private fun next(
            tokens: Tokens,
            link: Link
        ): Int =
            maxOf(
                link.index + 1,
                link.typeArguments?.let { it.last + 2 } ?: 0,
                link.calls.lastOrNull()?.let { tokens.partner(it) + 1 } ?: 0,
                link.lambda?.let { tokens.partner(it) + 1 } ?: 0
            )

        /** The range inside `<...>` right after a name, when it holds only names and the symbols of types. */
        private fun typeArguments(
            tokens: Tokens,
            open: Int
        ): IntRange? {
            val close = if (tokens.isSymbol(open, "<")) closingAngle(tokens, open) else -1
            val after = tokens.getOrNull(close + 1)
            val follows =
                close > open && after != null && (after.isSymbol("(") || after.isSymbol("{") || after.isSymbol("::"))
            return if (follows) (open + 1) until close else null
        }

        /** The index of the `>` that closes the `<` at [open], over names and the symbols of types, or -1. */
        private fun closingAngle(
            tokens: Tokens,
            open: Int
        ): Int {
            var depth = 0
            var index = open
            var close = -1
            while (close < 0 && index < tokens.size && typeToken(tokens[index])) {
                if (tokens[index].isSymbol("<")) depth++
                if (tokens[index].isSymbol(">") && --depth == 0) close = index
                index++
            }
            return close
        }

        private fun typeToken(token: Token): Boolean =
            token.kind == Token.Kind.WORD || (token.kind == Token.Kind.SYMBOL && token.text in TYPE_SYMBOLS)

        private fun sameLine(
            tokens: Tokens,
            index: Int
        ): Boolean = index in 1 until tokens.size && tokens.line(index) == tokens.line(index - 1)

        private val TRAILING_LAMBDAS = setOf("kotlin", "swift")
        private val TYPE_SYMBOLS = setOf(".", ",", "?", "*", ":", "<", ">")
    }
}

/** The chains of a file that start at a word in [names], such as every call of `assertThat`. */
fun Tokens.chains(names: Set<String>): List<Chain> =
    indices
        .filter { this[it].kind == Token.Kind.WORD && this[it].text in names && Chain.starts(this, it) }
        .mapNotNull { Chain.at(this, it) }

/**
 * A call in a source file: a link of a chain with its calls, and the qualified name of the chain up to that link, with
 * the first segment resolved by the imports, such as `java.lang.Thread.sleep` for `sleep(100)` after its import.
 */
class Call(
    val chain: Chain,
    val position: Int,
    val name: String
) {
    val link: Chain.Link get() = chain.links[position]

    /** The last segment of [name]. */
    val simpleName: String get() = link.name

    val line: Int get() = chain.tokens.line(link.index)

    /** The arguments of the first call in parentheses. */
    val arguments: List<IntRange> get() = chain.arguments(link)

    /** The links after this one, such as the checks after `assertThat(x)`. */
    val rest: List<Chain.Link> get() = chain.links.drop(position + 1)

    companion object {
        private val DECLARATIONS =
            setOf(
                "fun",
                "func",
                "function",
                "class",
                "object",
                "interface",
                "val",
                "var",
                "let",
                "const",
                "type",
                "struct",
                "enum",
                "typealias",
                "def",
                "import",
                "package"
            )
        private val KEYWORDS =
            setOf(
                "if",
                "for",
                "while",
                "when",
                "catch",
                "return",
                "else",
                "do",
                "try",
                "throw",
                "in",
                "is",
                "as",
                "switch",
                "case",
                "select",
                "range",
                "go",
                "defer",
                "typeof",
                "await",
                "void",
                "yield",
                "guard",
                "repeat",
                "new",
                "async",
                "super",
                "this",
                "init",
                "where"
            )

        /** Whether the word at [index] is declared there, such as after `fun` or after the receiver of a Go method. */
        private fun declared(
            tokens: Tokens,
            index: Int
        ): Boolean {
            val receiver = if (tokens.isSymbol(index - 1, ")")) tokens.partner(index - 1) else -1
            return tokens.getOrNull(index - 1)?.text in DECLARATIONS ||
                (receiver > 0 && tokens.isWord(receiver - 1, "func"))
        }

        /** The calls of [file], in the order of the code. */
        fun of(file: SourceFile): List<Call> {
            val tokens = file.tokens
            return tokens.indices
                .filter { index ->
                    tokens[index].kind == Token.Kind.WORD && Chain.starts(tokens, index) &&
                        tokens[index].text !in KEYWORDS && !declared(tokens, index)
                }.mapNotNull { Chain.at(tokens, it) }
                .flatMap { chain ->
                    chain.links.indices.filter { chain.links[it].called }.map { position ->
                        Call(
                            chain,
                            position,
                            file.imports.resolve(chain.links.take(position + 1).joinToString(".") { it.name })
                        )
                    }
                }
        }
    }
}

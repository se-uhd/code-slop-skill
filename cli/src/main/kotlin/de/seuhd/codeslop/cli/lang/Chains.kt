package de.seuhd.codeslop.cli.lang

/**
 * A chain of names, calls, and member accesses that starts at a name, such as `assertThat(x).describedAs("y")` or
 * `it.only.each([1])("t", f)`. Each [Link] is one name with its calls in parentheses and its trailing lambda in
 * braces. A line break before `.` continues the chain, and a line break before a bracket ends it, except before a
 * parenthesis in TypeScript, which has no statement end there. In TypeScript, a member in brackets with a string, such
 * as `test["only"]`, is a link of its own, and `f?.(x)` calls `f`.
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

    /** Whether the chain starts at the current object, `this` or `super`, as in `this.host.notify(x)`. */
    val currentObject: Boolean get() = links.first().name in CURRENT_OBJECT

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
            val syntax = ChainSyntax(tokens.file.language.id)
            val links = mutableListOf<Link>()
            var index = start
            var member: Int? = null
            do {
                val link = link(tokens, index, syntax, member)
                links += link
                index = postfix(tokens, maxOf(next(tokens, link), member?.plus(2) ?: 0))
                val bracket = tokens.isSymbol(index, "[") && sameLine(tokens, index)
                member = if (bracket && syntax.script) named(tokens, index) else null
                if (bracket && member == null) index = tokens.partner(index) + 1
                val dot = member == null && dot(tokens, index)
                if (dot) index++
            } while (member != null || dot)
            return Chain(tokens, links, maxOf(index - 1, start))
        }

        /** Whether the word at [index] starts a chain: No `.` or `?.` comes before it. */
        fun starts(
            tokens: Tokens,
            index: Int
        ): Boolean = !tokens.isSymbol(index - 1, ".") && !tokens.isSymbol(index - 1, "?.")

        private fun link(
            tokens: Tokens,
            nameIndex: Int,
            syntax: ChainSyntax,
            member: Int?
        ): Link {
            var index = if (member == null) nameIndex + 1 else member + 2
            val typeArguments = if (member == null) typeArguments(tokens, index) else null
            if (typeArguments != null) index = typeArguments.last + 2
            val calls = mutableListOf<Int>()
            var lambda: Int? = null
            var open = opening(tokens, label(tokens, index), syntax, lambda = true)
            while (open != null) {
                if (tokens.isSymbol(open, "(")) calls += open else lambda = open
                open = opening(tokens, label(tokens, tokens.partner(open) + 1), syntax, lambda == null)
            }
            val name = member ?: nameIndex
            return Link(tokens[name].text, name, typeArguments, calls, lambda)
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

        private fun typeArguments(
            tokens: Tokens,
            open: Int
        ): IntRange? {
            val close = if (tokens.isSymbol(open, "<")) closingAngle(tokens, open) else -1
            val after = tokens.getOrNull(label(tokens, close + 1))
            val follows =
                close > open && after != null && (after.isSymbol("(") || after.isSymbol("{") || after.isSymbol("::"))
            return if (follows) (open + 1) until close else null
        }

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

        private val TYPE_SYMBOLS = setOf(".", ",", "?", "*", ":", "<", ">")
    }
}

private class ChainSyntax(
    language: String
) {
    val script = language == SCRIPT
    val lambdas = language in TRAILING_LAMBDAS
}

private fun postfix(
    tokens: Tokens,
    from: Int
): Int {
    var index = from
    while ((tokens.isSymbol(index, "!!") || tokens.isSymbol(index, "!")) && sameLine(tokens, index)) index++
    return index
}

private fun dot(
    tokens: Tokens,
    index: Int
): Boolean {
    val dot = tokens.isSymbol(index, ".") || tokens.isSymbol(index, "?.")
    return index > 0 && dot && tokens.getOrNull(index + 1)?.kind == Token.Kind.WORD
}

private fun named(
    tokens: Tokens,
    open: Int
): Int? {
    val string = tokens.getOrNull(open + 1)
    val name = string?.takeIf { it.kind == Token.Kind.STRING && tokens.partner(open) == open + 2 }
    return if (name != null && IDENTIFIER.matches(name.text)) open + 1 else null
}

private fun label(
    tokens: Tokens,
    index: Int
): Int {
    val label = tokens.word(index) != null && tokens.isSymbol(index + 1, "@") && tokens.isSymbol(index + 2, "{")
    return if (label && sameLine(tokens, index)) index + 2 else index
}

private fun opening(
    tokens: Tokens,
    index: Int,
    syntax: ChainSyntax,
    lambda: Boolean
): Int? {
    val optional = syntax.script && tokens.isSymbol(index, "?.") && tokens.isSymbol(index + 1, "(")
    val open = if (optional && sameLine(tokens, index)) index + 1 else index
    val call = tokens.isSymbol(open, "(")
    val continues = sameLine(tokens, open) || (syntax.script && call)
    val bracket = call || (tokens.isSymbol(open, "{") && syntax.lambdas && lambda)
    return open.takeIf { continues && bracket && tokens.partner(it) > it }
}

private fun sameLine(
    tokens: Tokens,
    index: Int
): Boolean = index in 1 until tokens.size && tokens.line(index) == tokens.line(index - 1)

private const val SCRIPT = "typescript"
private val CURRENT_OBJECT = setOf("this", "super")
private val IDENTIFIER = Regex("""^[A-Za-z_$][\w$]*$""")
private val TRAILING_LAMBDAS = setOf("kotlin", "swift")

/**
 * A call in a source file: a link of a chain with its calls, and the qualified name of the chain up to that link. The
 * imports resolve its first segment, as in `java.lang.Thread.sleep` for `sleep(100)` after its import.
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
        private val TYPE_PARAMETER_ENDS = setOf("{", "}", "(", ")", ";", "=")

        private val MEMBER_ACCESS = setOf(".", "?.", "::")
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
                "init",
                "where"
            )

        private fun declared(
            tokens: Tokens,
            index: Int
        ): Boolean {
            val receiver = if (tokens.isSymbol(index - 1, ")")) tokens.partner(index - 1) else -1
            val before = beforeTypeParameters(tokens, index - 1)
            val member = tokens.getOrNull(before - 1)?.text in MEMBER_ACCESS
            val declaration = tokens.getOrNull(before)?.text in DECLARATIONS && !member
            return (declaration && tokens.line(index - 1) == tokens.line(index)) ||
                (receiver > 0 && tokens.isWord(receiver - 1, "func"))
        }

        private fun beforeTypeParameters(
            tokens: Tokens,
            end: Int
        ): Int {
            var depth = 0
            var position = end
            while (position >= 0) {
                val token = tokens[position]
                val angles = token.kind == Token.Kind.SYMBOL && token.text.all { it == '<' || it == '>' }
                if (!angles && (position == end || token.text in TYPE_PARAMETER_ENDS)) break
                if (angles) depth += token.text.count { it == '>' } - token.text.count { it == '<' }
                if (angles && depth <= 0) return if (depth == 0 && position < end) position - 1 else end
                position--
            }
            return end
        }

        /**
         * The calls of [file], in the order of the code. A reserved word, such as `assert` in Python, does not start a
         * call, but `await` in Kotlin is a name, as in Awaitility. A call through `this` or `super` keeps the word in
         * its name, as in `this.host.notify`, and `this(x)` and `super(x)` of a constructor are not calls.
         */
        fun of(file: SourceFile): List<Call> {
            val tokens = file.tokens
            val keywords = (if (file.language.id == "kotlin") KEYWORDS - "await" else KEYWORDS) + file.language.reserved
            return tokens.indices
                .filter { index ->
                    tokens[index].kind == Token.Kind.WORD && Chain.starts(tokens, index) &&
                        tokens[index].text !in keywords && !declared(tokens, index)
                }.mapNotNull { Chain.at(tokens, it) }
                .flatMap { chain ->
                    chain.links.indices
                        .filter { chain.links[it].called && (it > 0 || !chain.currentObject) }
                        .map { position ->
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

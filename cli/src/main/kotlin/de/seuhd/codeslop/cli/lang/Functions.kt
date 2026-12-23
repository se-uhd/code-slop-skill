package de.seuhd.codeslop.cli.lang

/**
 * A function that a source file declares with a name: the [name], the [offset] of the name, and the offsets of the
 * [body]. The body starts at the brace that opens it, or at the expression after `=` or `=>`. The head starts at
 * [start], such as the `function` before the name of a shell function.
 */
data class DeclaredFunction(
    val name: String,
    val offset: Int,
    val body: IntRange,
    val start: Int = offset
)

/**
 * The named functions of a source file and the calls of them. A head of [LanguageAdapter.functions] starts a
 * declaration. Its body is the next pair of braces or the expression after `=` or `=>`, after the brackets of the
 * parameters and a result type. A line break before the body ends the declaration without a body, unless a brace opens
 * the next line. A semicolon ends it as well. The functions of a shell file come from the syntax tree of shfmt.
 */
object Functions {
    private const val NAME = "name"

    /** The functions of [file] with a body, in the order of the code. */
    fun of(file: SourceFile): List<DeclaredFunction> {
        if (file.language.id == SHELL) return shell(file)
        val line = { index: Int -> file.tokens.line(index) }
        return file.language.functions
            ?.findAll(file.code)
            ?.mapNotNull { match ->
                match.groups[NAME]?.let { name ->
                    body(file.tokens, file.tokens.indexAt(name.range.first), line)?.let {
                        DeclaredFunction(name.value, name.range.first, it)
                    }
                }
            }?.toList()
            .orEmpty()
    }

    private fun shell(file: SourceFile): List<DeclaredFunction> =
        file.shellTree.functions.map {
            DeclaredFunction(it.name, it.nameStart, it.body.start until it.body.end, it.start)
        }

    private fun body(
        tokens: Tokens,
        name: Int,
        lineOf: (Int) -> Int
    ): IntRange? {
        var line = lineOf(name)
        var gap = false
        val stop =
            tokens.forward(name).drop(1).firstOrNull { index ->
                val body = tokens.isSymbol(index, "{")
                gap = lineOf(index) > line && !(body && lineOf(index) == line + 1)
                line = lineOf(tokens.group(index).last)
                gap || body || tokens[index].text in ENDS
            }
        return stop?.takeIf { !gap }?.let { index ->
            when {
                tokens.isSymbol(index, "{") -> braces(tokens, index)
                tokens.isSymbol(index, "=") || tokens.isSymbol(index, "=>") -> expression(tokens, index + 1)
                else -> null
            }
        }
    }

    private fun braces(
        tokens: Tokens,
        open: Int
    ): IntRange? = tokens.pair(open)?.let { tokens[it.first].start until tokens[it.last].end }

    private val ENDS = setOf("=", "=>", ";", ")", "]", "}")

    private fun expression(
        tokens: Tokens,
        start: Int
    ): IntRange? = start.takeIf { it < tokens.size }?.let { tokens[it].start until tokens[tokens.statementEnd(it)].end }

    /**
     * The calls in [file] of the functions [names], each with the name and its offset. A call is a shell command, or,
     * in another language, a call without an object or on the current object, such as `this.check(x)`.
     */
    fun calls(
        file: SourceFile,
        names: Set<String>
    ): List<Pair<String, Int>> {
        val declared = file.functions.map { it.offset }.toSet()
        val calls =
            if (file.language.id == SHELL) {
                file.shellTree.commands
                    .filter { it.name in names }
                    .map { it.name to it.start }
            } else {
                file.calls
                    .filter { call ->
                        call.simpleName in names &&
                            call.chain.links
                                .take(call.position)
                                .all(::current)
                    }.map { it.simpleName to file.tokens[it.link.index].start }
            }
        return calls.filter { it.second !in declared }
    }

    private fun current(link: Chain.Link): Boolean = link.name in CURRENT

    private val CURRENT = setOf("this", "self", "super")
    private const val SHELL = "shell"
}

package de.seuhd.codeslop.cli.lang

/**
 * A function that a source file declares with a name: the [name], the [offset] of the name, and the offsets of the
 * [body]. The body starts at the brace that opens it, or at the expression after `=` or `=>`.
 */
data class DeclaredFunction(
    val name: String,
    val offset: Int,
    val body: IntRange
)

/**
 * The named functions of a source file and the calls of them. A head of [LanguageAdapter.functions] starts a
 * declaration. Its body is the next pair of braces or the expression after `=` or `=>`, after the brackets of the
 * parameters and a result type. A line break before the body ends the declaration without a body, unless a brace opens
 * the next line, as the shell allows. A semicolon ends it as well.
 */
object Functions {
    private const val NAME = "name"

    /** The functions of [file] with a body, in the order of the code. */
    fun of(file: SourceFile): List<DeclaredFunction> {
        val pattern = file.language.functions ?: return emptyList()
        val tokens = file.tokens
        return pattern
            .findAll(file.code)
            .mapNotNull { match ->
                val name = match.groups[NAME] ?: return@mapNotNull null
                body(tokens, tokens.indexAt(match.range.last + 1))?.let {
                    DeclaredFunction(name.value, name.range.first, it)
                }
            }.toList()
    }

    private fun body(
        tokens: Tokens,
        from: Int
    ): IntRange? {
        var line = tokens.line(from - 1)
        var gap = false
        val stop =
            tokens.forward(from).firstOrNull { index ->
                val opens = tokens.isSymbol(index, "{")
                gap = tokens.line(index) > line && !(opens && tokens.line(index) == line + 1)
                line = tokens.line(tokens.group(index).last)
                gap || opens || tokens[index].text in ENDS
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
     * The calls in [file] of the functions [names], each with the name and the offset of the name. A call is a command
     * of the shell, or a call in another language without an object or on the current one, such as `this.check(x)`.
     */
    fun calls(
        file: SourceFile,
        names: Set<String>
    ): List<Pair<String, Int>> {
        if (names.isEmpty()) return emptyList()
        val declared = file.functions.map { it.offset }.toSet()
        val calls =
            if (file.language.syntax == Syntax.Shell) {
                val commands = ShellCommands(file)
                commands.lines.indices
                    .flatMap { commands.commands(it + 1) }
                    .filter { it.name in names }
                    .map { it.name to it.nameOffset }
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
}

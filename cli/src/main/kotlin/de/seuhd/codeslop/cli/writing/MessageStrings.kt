package de.seuhd.codeslop.cli.writing

import de.seuhd.codeslop.cli.catalog.Profile
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Token
import de.seuhd.codeslop.cli.lang.Tokens

/**
 * The string tokens of the messages of a source file. A message is a string in a call, after a command, or in the
 * value of a variable that `[messages]` of the comment profile or of the repository names. Every string of a file of
 * its `files` is one too. A call takes its arguments and its trailing lambda, and a command its strings up to its end
 * or the bracket that closes its substitution. A variable takes the bracket or the line that `=` or `+=` assigns.
 */
object MessageStrings {
    /** The indices of the string tokens of the messages of [file] with the settings of the [repository]. */
    fun of(
        file: SourceFile,
        repository: MessageSettings
    ): List<Int> {
        val table = profile(file.language.id)
        val calls = table.strings("calls").orEmpty().map(::Regex) + repository.calls
        val commands =
            table
                .strings("commands")
                .orEmpty()
                .toSet()
                .let { if (it.isEmpty()) it else it + repository.commands }
        val tokens = file.tokens
        return if (repository.files.any { it.matches(file.path) }) {
            tokens.indices.filter { tokens[it].kind == Token.Kind.STRING }
        } else {
            buildList {
                addAll(callStrings(file, calls))
                addAll(commandStrings(tokens, commands))
                addAll(variableStrings(tokens, repository.variables))
            }
        }
    }

    private fun callStrings(
        file: SourceFile,
        calls: List<Regex>
    ): List<Int> {
        if (calls.isEmpty()) return emptyList()
        val tokens = file.tokens
        return file.calls
            .filter { call -> calls.any { it.matches(call.simpleName) || it.matches(call.name) } }
            .flatMap { call ->
                val lambda = call.link.lambda
                val body =
                    if (lambda == null) IntRange.EMPTY else lambda + 1 until maxOf(lambda + 1, tokens.partner(lambda))
                (call.arguments.flatten() + body.toList()).filter { tokens[it].kind == Token.Kind.STRING }
            }
    }

    private fun commandStrings(
        tokens: Tokens,
        commands: Set<String>
    ): List<Int> =
        tokens.indices
            .filter { index ->
                val token = tokens[index]
                token.kind == Token.Kind.WORD && token.text in commands && startsCommand(tokens, index)
            }.flatMap { index ->
                (index + 1 until tokens.size)
                    .takeWhile {
                        tokens.line(it) == tokens.line(index) && tokens[it].text !in SEPARATORS &&
                            tokens.partner(it) !in 0 until index
                    }.filter { tokens[it].kind == Token.Kind.STRING }
            }

    private fun variableStrings(
        tokens: Tokens,
        variables: List<Regex>
    ): List<Int> =
        tokens.indices
            .filter { index ->
                tokens[index].kind == Token.Kind.WORD && variables.any { it.matches(tokens[index].text) }
            }.flatMap { index -> value(tokens, index).filter { tokens[it].kind == Token.Kind.STRING } }

    private fun value(
        tokens: Tokens,
        name: Int
    ): IntRange {
        val key = tokens.getOrNull(name + 1)?.takeIf { it.text == "[" }?.let { tokens.partner(name + 1) }
        val operator = if (key == null) name + 1 else key + 1
        val first = operator + 1
        val assigns = key != -1 && tokens.getOrNull(operator)?.text in ASSIGNMENTS && first < tokens.size
        return if (assigns) first..end(tokens, first) else IntRange.EMPTY
    }

    private fun end(
        tokens: Tokens,
        first: Int
    ): Int {
        var end = first
        var next = first
        while (next < tokens.size && tokens.line(next) == tokens.line(first) && tokens[next].text != ";") {
            end = maxOf(next, tokens.partner(next))
            next = end + 1
        }
        return end
    }

    private fun startsCommand(
        tokens: Tokens,
        index: Int
    ): Boolean = index == 0 || tokens.line(index - 1) != tokens.line(index) || tokens[index - 1].text in SEPARATORS

    private fun profile(language: String): Config =
        Profile.bundled
            .firstOrNull { it.id == "$language/comments" }
            ?.config
            ?.table("messages") ?: Config.EMPTY

    private val SEPARATORS = setOf(";", "&&", "||", "|", "then", "do", "else", "(", "{")
    private val ASSIGNMENTS = setOf("=", "+=")
}

package de.seuhd.codeslop.cli.tests.detectors.common

import de.seuhd.codeslop.cli.lang.Call
import de.seuhd.codeslop.cli.lang.ShellCommands
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Span
import de.seuhd.codeslop.cli.lang.Syntax
import de.seuhd.codeslop.cli.lang.Token
import de.seuhd.codeslop.cli.lang.Tokens
import de.seuhd.codeslop.cli.tests.Phrases
import de.seuhd.codeslop.cli.tests.ScanContext

internal object AssertedTexts {
    private val MESSAGES = setOf("as", "describedAs", "withFailMessage", "overridingErrorMessage")
    private val ABSENT =
        Regex("""^(?:not|doesNot|isNot|hasNo|Not|No|assertNot|assertFalse|XCTAssertNot|XCTAssertFalse|refute)\w*$""")
    private val SINGLE = Regex("""(?:True|False|Null|Nil|Empty|ok|Error|Zero|assert)$""")
    private val CONTAINS = setOf("strings.Contains", "strings.HasPrefix", "strings.HasSuffix", "bytes.Contains")
    private val EXPECTATIONS = setOf("andExpect", "andExpectAll")
    private val EQUALITY = setOf("slices.Equal", "reflect.DeepEqual", "cmp.Equal", "cmp.Diff", "maps.Equal")
    private val STOPS = setOf("&&", "||", "{", ";", ",", "=", ":=", "?", ":")
    private val OPENING = setOf("(", "[", "{")
    private val CLOSING = setOf(")", "]", "}")
    private val COMPARISONS = setOf("==", "!=", "===", "!==")

    const val I1 = "I1"
    const val I1_MIN_WORDS = 3

    fun of(
        file: SourceFile,
        context: ScanContext,
        minWords: Int,
        spelled: Boolean
    ): List<Pair<Span, String>> {
        val asserted = of(file).filter { (_, text) -> Phrases.words(text) >= minWords }
        val productionMinWords = context.ruleConfig(I1).int("min-words") ?: I1_MIN_WORDS
        val production =
            if (asserted.isEmpty()) {
                emptyList()
            } else {
                context.productionPhrases(file.language.id).filter { Phrases.words(it) >= productionMinWords }
            }
        return asserted.filter { (_, text) ->
            production.any { Phrases.contains(text, it) || Phrases.contains(it, text) } == spelled
        }
    }

    fun of(file: SourceFile): List<Pair<Span, String>> {
        val ranges = if (file.language.syntax is Syntax.Shell) shell(file) else code(file)
        return file.strings
            .filter { span -> ranges.any { span.start in it } }
            .map { it to Phrases.normalize(file.text.substring(it.range)) }
    }

    private fun code(file: SourceFile): List<IntRange> {
        val tokens = file.tokens
        val compared =
            tokens.indices
                .filter { tokens[it].kind == Token.Kind.SYMBOL && tokens[it].text in COMPARISONS }
                .flatMap { listOf(operand(tokens, it, -1), operand(tokens, it, 1)) }
                .filter { !it.isEmpty() }
        return (file.calls.flatMap { values(file, it) } + compared).map {
            tokens[it.first].start until
                tokens[it.last].end
        }
    }

    private fun operand(
        tokens: Tokens,
        operator: Int,
        direction: Int
    ): IntRange {
        var index = operator + direction
        var last = operator
        while (index in 0 until tokens.size && !stops(tokens[index], direction)) {
            last = index
            val partner = tokens.partner(index)
            if (partner >= 0 && (partner - index) * direction > 0) last = partner
            index = last + direction
        }
        return if (direction > 0) (operator + 1)..last else last until operator
    }

    private fun stops(
        token: Token,
        direction: Int
    ): Boolean {
        val open = if (direction > 0) token.text in CLOSING else token.text in OPENING
        return token.text in STOPS || (token.kind == Token.Kind.SYMBOL && open) ||
            token.isWord("if", "return", "case", "else")
    }

    private fun values(
        file: SourceFile,
        call: Call
    ): List<IntRange> {
        val name = call.name.substringAfterLast('.')
        val root =
            call.chain.links
                .first()
                .name
        return when {
            name.startsWith("assertThat") || (call.position == 0 && name == "expect") -> {
                chained(call)
            }

            call.name in CONTAINS -> {
                call.arguments.drop(1).take(1)
            }

            call.name in EQUALITY || name in EXPECTATIONS -> {
                call.arguments
            }

            ABSENT.matches(call.simpleName) -> {
                emptyList()
            }

            name.startsWith("assert") || name.startsWith("XCTAssert") ||
                (call.position == 1 && root in setOf("assert", "require")) -> {
                function(file, call)
            }

            else -> {
                emptyList()
            }
        }
    }

    private fun chained(entry: Call): List<IntRange> {
        val values = entry.arguments.take(if (entry.simpleName == "expect") 1 else entry.arguments.size).toMutableList()
        for (link in entry.rest.takeWhile { it.name != "not" }) {
            if (link.name !in MESSAGES &&
                !ABSENT.matches(link.name)
            ) {
                link.calls.forEach { values += entry.chain.tokens.arguments(it) }
            }
        }
        return values
    }

    private fun function(
        file: SourceFile,
        call: Call
    ): List<IntRange> {
        val tokens = file.tokens
        val arguments =
            call.arguments.filter {
                !(
                    tokens.isWord(it.first, "message") &&
                        tokens.isSymbol(it.first + 1, "=")
                )
            }
        val skip = if (file.language.id == "go") 1 else 0
        val count = if (SINGLE.containsMatchIn(call.simpleName)) 1 else 2
        val lambda = call.link.lambda?.let { (it + 1) until tokens.partner(it) }
        return arguments.drop(skip).take(count) + listOfNotNull(lambda)
    }

    private fun shell(file: SourceFile): List<IntRange> {
        val commands = ShellCommands(file)
        return commands.lines.indices
            .flatMap { commands.commands(it + 1) }
            .filter(::check)
            .map { it.offset until it.end }
    }

    private fun check(command: ShellCommands.Command): Boolean {
        val name = command.name
        val grep = name == "grep" && "-v" !in command.arguments && command.words.firstOrNull() != "!"
        return name in setOf("[", "[[", "test") || name.startsWith("assert") || grep
    }
}

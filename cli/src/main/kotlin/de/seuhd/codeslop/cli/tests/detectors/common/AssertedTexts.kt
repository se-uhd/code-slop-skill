package de.seuhd.codeslop.cli.tests.detectors.common

import de.seuhd.codeslop.cli.lang.Call
import de.seuhd.codeslop.cli.lang.ShellCommands
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Span
import de.seuhd.codeslop.cli.lang.Syntax
import de.seuhd.codeslop.cli.lang.Token
import de.seuhd.codeslop.cli.lang.Tokens
import de.seuhd.codeslop.cli.lang.backward
import de.seuhd.codeslop.cli.lang.forward
import de.seuhd.codeslop.cli.lang.group
import de.seuhd.codeslop.cli.lang.inside
import de.seuhd.codeslop.cli.tests.Phrases
import de.seuhd.codeslop.cli.tests.ScanContext

/**
 * The string literals that an assertion compares: the arguments of `assertThat` or `expect` and of their checks, the
 * values of an assertion function, a string next to `==` or `!=`, and the words of a check command in shell. The name
 * of a test, the message of an assertion, and a check that a text is absent are no compared texts.
 */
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

    /**
     * The asserted texts of [file] with at least [minWords] words that the production code spells out, or with
     * [spelled] false those that it does not. A production phrase counts with as many words as rule I1 asks for.
     */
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
                .flatMap { listOf(left(tokens, it), right(tokens, it)) }
                .filter { !it.isEmpty() }
        return (file.calls.flatMap { values(file, it) } + compared).map {
            tokens[it.first].start until
                tokens[it.last].end
        }
    }

    /** The operand left of the comparison at [operator], back to `&&`, `{`, a comma, or an open bracket. */
    private fun left(
        tokens: Tokens,
        operator: Int
    ): IntRange {
        val first = tokens.backward(operator - 1).takeWhile { !stops(tokens[it], OPENING) }.lastOrNull()
        return (first?.let { tokens.group(it).first } ?: operator) until operator
    }

    /** The operand right of the comparison at [operator], up to `&&`, `{`, a comma, or a closing bracket. */
    private fun right(
        tokens: Tokens,
        operator: Int
    ): IntRange {
        val last = tokens.forward(operator + 1).takeWhile { !stops(tokens[it], CLOSING) }.lastOrNull()
        return (operator + 1)..(last?.let { tokens.group(it).last } ?: operator)
    }

    private fun stops(
        token: Token,
        brackets: Set<String>
    ): Boolean =
        token.text in STOPS || (token.kind == Token.Kind.SYMBOL && token.text in brackets) ||
            token.isWord("if", "return", "case", "else")

    /** The token ranges of the values that [call] compares, if it is an assertion. */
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

    /** The values of `assertThat(x).isEqualTo(y)` or `expect(x).toBe(y)`, without messages and checks of absence. */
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

    /** The values of an assertion function, such as `assertEquals(a, b, message)` or `assert.Equal(t, a, b)`. */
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
        val lambda = call.link.lambda?.let { tokens.inside(it) }
        return arguments.drop(skip).take(count) + listOfNotNull(lambda)
    }

    /** The offsets of the check commands of a shell file, such as `[ "$output" = "x" ]`, `assert_output`, or `grep`. */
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

package de.seuhd.codeslop.cli.tests.detectors.common

import de.seuhd.codeslop.cli.catalog.Profile
import de.seuhd.codeslop.cli.lang.Call
import de.seuhd.codeslop.cli.lang.ShellCommands
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Span
import de.seuhd.codeslop.cli.lang.Syntax
import de.seuhd.codeslop.cli.lang.Token
import de.seuhd.codeslop.cli.lang.Tokens
import de.seuhd.codeslop.cli.lang.backward
import de.seuhd.codeslop.cli.lang.continues
import de.seuhd.codeslop.cli.lang.forward
import de.seuhd.codeslop.cli.lang.group
import de.seuhd.codeslop.cli.lang.inside
import de.seuhd.codeslop.cli.tests.Phrases
import de.seuhd.codeslop.cli.tests.ScanContext

internal object AssertedTexts {
    private val MESSAGES = setOf("as", "describedAs", "withFailMessage", "overridingErrorMessage")
    private val ABSENT =
        Regex("""^(?:not|doesNot|isNot|hasNo|Not|No|assertNot|assertFalse|XCTAssertNot|XCTAssertFalse|refute)\w*$""")
    private val EXPECTATIONS = setOf("andExpect", "andExpectAll")
    private val EQUALITY = setOf("slices.Equal", "reflect.DeepEqual", "cmp.Equal", "cmp.Diff", "maps.Equal")
    private val STOPS = setOf("&&", "||", "{", ";", ",", "=", ":=", "?", ":")
    private val OPENING = setOf("(", "[", "{")
    private val CLOSING = setOf(")", "]", "}")
    private val COMPARISONS = setOf("==", "!=", "===", "!==")

    private const val GO = "go"
    private const val SHELL = "shell"
    private const val ASSERT = "assert"

    const val PRODUCTION_TEXT = "repeats-production-text"
    const val PRODUCTION_TEXT_MIN_WORDS = 3

    /**
     * The asserted string literals of [file] with a text that the production code spells out as well. Without
     * [spelled], the literals with a text of at least [minWords] words and none that it spells out. A template counts
     * once, at its start, with the first literal part that decides.
     */
    fun of(
        file: SourceFile,
        context: ScanContext,
        minWords: Int,
        spelled: Boolean
    ): List<Pair<Span, String>> {
        val productionMinWords = context.ruleConfig(PRODUCTION_TEXT).int("min-words") ?: PRODUCTION_TEXT_MIN_WORDS
        val searches = context.searches(file)
        val asserted =
            literals(file, searches).filter { parts -> parts.any { (_, text) -> Phrases.words(text) >= minWords } }
        if (asserted.isEmpty()) return emptyList()
        val production = context.phraseIndex(file.language.id, productionMinWords)
        return asserted.mapNotNull { parts ->
            val texts = parts.map { (_, text) -> text }
            val matched = texts.firstOrNull { Phrases.words(it) >= productionMinWords && production.matches(it) }
            val long = texts.first { Phrases.words(it) >= minWords }
            val text = if (spelled) matched else long.takeIf { matched == null }
            text?.let { parts.first().first to it }
        }
    }

    private fun literals(
        file: SourceFile,
        searches: Profile.Searches
    ): List<List<Pair<Span, String>>> {
        val shell = file.language.syntax is Syntax.Shell
        val testify = if (file.language.id == GO) TestifyAssertions.Objects.of(file) else null
        val ranges = Ranges(if (shell) shell(file) else code(file, testify))
        val absent = Ranges(AbsentTexts.of(file, testify, searches))
        val templates = file.parts.map { it.template }.distinct()
        return file.strings
            .filter { span -> span.start in ranges && span.start !in absent }
            .groupBy { span ->
                templates.filter { span.start >= it.start && span.end <= it.end }.minByOrNull { it.start }
            }.flatMap { (template, spans) -> if (template == null) spans.map { listOf(it) } else listOf(spans) }
            .map { spans -> spans.map { it to Phrases.normalize(file.text.substring(it.range)) } }
    }

    private fun code(
        file: SourceFile,
        testify: TestifyAssertions.Objects?
    ): List<IntRange> {
        val tokens = file.tokens
        val reserved = file.language.reserved
        val compared =
            tokens.indices
                .filter { tokens[it].kind == Token.Kind.SYMBOL && tokens[it].text in COMPARISONS }
                .flatMap { listOf(left(tokens, it, reserved), right(tokens, it, reserved)) }
                .filter { !it.isEmpty() }
        val values =
            file.calls.flatMap { call ->
                values(file, call, testify?.let { TestifyAssertions.arguments(file, call, it) })
            }
        return buildList {
            addAll(values)
            addAll(compared)
            addAll(AssertStatements.conditions(file))
        }.map {
            tokens[it.first].start until
                tokens[it.last].end
        }
    }

    private fun left(
        tokens: Tokens,
        operator: Int,
        reserved: Set<String>
    ): IntRange {
        var first = operator
        for (index in tokens.backward(operator - 1)) {
            if (stops(tokens[index], OPENING, reserved) || !tokens.continues(index, first)) break
            first = tokens.group(index).first
        }
        return first until operator
    }

    private fun right(
        tokens: Tokens,
        operator: Int,
        reserved: Set<String>
    ): IntRange {
        var last = operator
        for (index in tokens.forward(operator + 1)) {
            if (stops(tokens[index], CLOSING, reserved) || !tokens.continues(last, index)) break
            last = tokens.group(index).last
        }
        return (operator + 1)..last
    }

    private fun stops(
        token: Token,
        brackets: Set<String>,
        reserved: Set<String>
    ): Boolean =
        token.text in STOPS || (token.kind == Token.Kind.SYMBOL && token.text in brackets) ||
            token.isWord("if", "return", "case", "else") || token.isWord(*reserved.toTypedArray())

    private fun values(
        file: SourceFile,
        call: Call,
        asserted: List<IntRange>?
    ): List<IntRange> {
        val name = call.name.substringAfterLast('.')
        return when {
            AssertionSignatures.entry(call) -> {
                chained(call)
            }

            call.name in AbsentTexts.CONTAINS -> {
                call.arguments.drop(1).take(1)
            }

            call.name in EQUALITY || name in EXPECTATIONS -> {
                call.arguments
            }

            ABSENT.matches(call.simpleName) -> {
                emptyList()
            }

            asserted != null || AssertionSignatures.assertion(call) -> {
                function(file, call, asserted)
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
        call: Call,
        asserted: List<IntRange>?
    ): List<IntRange> {
        val tokens = file.tokens
        val arguments = asserted ?: call.arguments.drop(if (file.language.id == GO) 1 else 0)
        val values = arguments.filter { !(tokens.isWord(it.first, "message") && tokens.isSymbol(it.first + 1, "=")) }
        val lambda = call.link.lambda?.let { tokens.inside(it) }
        val signature = AssertionSignatures.of(file.language.id, call.simpleName, testify = asserted != null)
        return signature.values(values, lambda)
    }

    private fun shell(file: SourceFile): List<IntRange> {
        val commands = ShellCommands(file)
        return commands.lines.indices
            .flatMap { commands.commands(it + 1) }
            .flatMap { command ->
                when {
                    command.name.startsWith(ASSERT) -> {
                        AssertionSignatures.of(SHELL, command.name, testify = false).values(command.argumentSpans, null)
                    }

                    check(command) -> {
                        listOf(command.offset until command.end)
                    }

                    else -> {
                        emptyList()
                    }
                }
            }
    }

    private fun check(command: ShellCommands.Command): Boolean {
        val name = command.name
        val grep = name == "grep" && "-v" !in command.arguments && command.words.firstOrNull() != "!"
        val test = name in setOf("[", "[[", "test") && !AbsentTexts.absent(command)
        return test || grep
    }
}

private class Ranges(
    ranges: List<IntRange>
) {
    private val merged = mutableListOf<IntRange>()
    private val starts: IntArray

    init {
        for (range in ranges.filter { !it.isEmpty() }.sortedBy { it.first }) {
            val last = merged.lastOrNull()
            if (last != null && range.first <= last.last + 1) {
                merged[merged.size - 1] = last.first..maxOf(last.last, range.last)
            } else {
                merged += range
            }
        }
        starts = IntArray(merged.size) { merged[it].first }
    }

    operator fun contains(offset: Int): Boolean {
        val found = starts.binarySearch(offset)
        val index = if (found >= 0) found else -found - 2
        return index >= 0 && offset in merged[index]
    }
}

package de.seuhd.codeslop.cli.tests.detectors.common

import de.seuhd.codeslop.cli.catalog.Profile
import de.seuhd.codeslop.cli.lang.Call
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Span
import de.seuhd.codeslop.cli.lang.Token
import de.seuhd.codeslop.cli.lang.Tokens
import de.seuhd.codeslop.cli.lang.backward
import de.seuhd.codeslop.cli.lang.continues
import de.seuhd.codeslop.cli.lang.forward
import de.seuhd.codeslop.cli.lang.group
import de.seuhd.codeslop.cli.lang.inside
import de.seuhd.codeslop.cli.lang.shell.ShellCommand
import de.seuhd.codeslop.cli.tests.PhraseIndex
import de.seuhd.codeslop.cli.tests.Phrases
import de.seuhd.codeslop.cli.tests.ScanContext
import de.seuhd.codeslop.cli.tests.doubles
import de.seuhd.codeslop.cli.tests.searches
import de.seuhd.codeslop.cli.tests.searchesOf

internal object AssertedTexts {
    private val MESSAGES = setOf("as", "describedAs", "withFailMessage", "overridingErrorMessage")
    private val ABSENT =
        Regex("""^(?:not|doesNot|isNot|hasNo|Not|No|assertNot|assertFalse|XCTAssertNot|XCTAssertFalse|refute)\w*$""")
    private val EQUALITY = setOf("slices.Equal", "reflect.DeepEqual", "cmp.Equal", "cmp.Diff", "maps.Equal")
    private val STOPS = setOf("&&", "||", "{", ";", ",", "=", ":=", "?", ":")
    private val OPENING = setOf("(", "[", "{")
    private val CLOSING = setOf(")", "]", "}")
    private val COMPARISONS = setOf("==", "!=", "===", "!==")

    private val OPTION_OR_NAME = Regex("""(?:^|[\s"'(=])--?[A-Za-z]|(?<![$\w{])(?=\w*[A-Za-z])\w*_\w*""")

    private const val GO = "go"
    private const val SHELL = "shell"
    private const val ASSERT = "assert"
    private const val REFUTE = "refute"
    private const val GREP = "grep"

    const val PRODUCTION_TEXT = "fragile-test"

    // External: https://www.dictionary.com/browse/several prose of several words, "being more than two but fewer
    // than many"
    const val PRODUCTION_TEXT_MIN_WORDS = 3

    /**
     * The asserted string literals of [file] with a text that matches a phrase of the production code. Without
     * [spelled], the literals with prose of at least [minWords] words that does not match a phrase. A template counts
     * once, at its first literal, with the first part that gives the result. Text from the test itself does not count.
     */
    fun of(
        file: SourceFile,
        context: ScanContext,
        minWords: Int,
        spelled: Boolean
    ): List<Pair<Span, String>> {
        val productionMinWords = context.ruleConfig(PRODUCTION_TEXT).int("min-words") ?: PRODUCTION_TEXT_MIN_WORDS
        val literals = literals(file, context).filter { (_, parts) -> parts.any { Phrases.words(it.text) >= minWords } }
        if (literals.isEmpty()) return emptyList()
        val production = context.phraseIndex(file.language.id, productionMinWords)
        val asserted =
            literals
                .map { (span, parts) -> span to parts.flatMap { it.compared(production) } }
                .filter { (_, texts) -> texts.any { Phrases.words(it) >= minWords } }
        return asserted.mapNotNull { (span, texts) ->
            val matched = texts.firstOrNull { Phrases.words(it) >= productionMinWords && production.matches(it) }
            val long = texts.firstOrNull { Phrases.words(it) >= minWords && !OPTION_OR_NAME.containsMatchIn(it) }
            val text = if (spelled) matched else long.takeIf { matched == null }
            text?.let { span to it }
        }
    }

    private fun literals(
        file: SourceFile,
        context: ScanContext
    ): List<Pair<Span, List<Part>>> {
        val shell = file.language.id == SHELL
        val testify = if (file.language.id == GO) TestifyAssertions.Objects.of(file) else null
        val compared = if (shell) shell(file) else code(file, testify, context.searchesOf(file.language.id))
        val absent = AbsentTexts.of(file, testify, context.searches(file))
        val excluded = Ranges(absent)
        val tests = lazy { TestSpans(file) }
        val arguments = Ranges(compared.inputs)
        val given = Ranges(compared.inputs + LocalVariables.of(file, compared.names, tests).map { it.range })
        val locals = LocalVariables.of(file, compared.reads, tests)
        val expected = locals.filter { local -> local.reads.any { it !in excluded } }
        val ranges =
            Ranges(
                buildList {
                    addAll(compared.values)
                    addAll(expected.map { it.range })
                    addAll(LoopRows.of(file, compared.values))
                }
            )
        val patterns = Patterns(file)
        val inputs by lazy {
            val checks =
                buildList {
                    addAll(compared.values)
                    addAll(compared.checks)
                    addAll(absent)
                    addAll(locals.map { it.range })
                    addAll(Inputs.doubles(file, context.doubles(file)))
                    for ((call, condition) in AbsentTexts.failures(file)) {
                        addAll(listOfNotNull(call, condition).map(file.tokens::offsets))
                    }
                }
            Inputs(file, checks, tests.value, file.strings.filter { it.start in given })
        }
        val templates = OuterTemplates(file.parts.map { it.template })
        return file.strings
            .filter { span -> span.start in ranges && span.start !in excluded && span.start !in arguments }
            .groupBy(templates::around)
            .flatMap { (template, spans) -> if (template == null) spans.map { listOf(it) } else listOf(spans) }
            .map { spans ->
                spans.first() to
                    spans.flatMap { span ->
                        val raw = file.text.substring(span.range)
                        val texts = if (patterns.matches(span)) Patterns.parts(raw) else listOf(Phrases.normalize(raw))
                        val local = expected.firstOrNull { span.start in it.range }
                        val used by lazy { local?.uses?.any(inputs::outside) == true }
                        texts.map { text ->
                            Part(text) { production ->
                                if (used) emptyList() else inputs.rest(span, text, production::matches)
                            }
                        }
                    }
            }
    }

    private fun code(
        file: SourceFile,
        testify: TestifyAssertions.Objects?,
        library: Profile.Queries
    ): Compared {
        val tokens = file.tokens
        val reserved = file.language.reserved
        val compared =
            tokens.indices
                .filter { tokens[it].kind == Token.Kind.SYMBOL && tokens[it].text in COMPARISONS }
                .flatMap { listOf(left(tokens, it, reserved), right(tokens, it, reserved)) }
                .filter { !it.isEmpty() }
        val assertions =
            file.calls.mapNotNull { call ->
                values(file, call, testify?.let { TestifyAssertions.arguments(file, call, it) })?.let { call to it }
            }
        val values =
            buildList {
                addAll(assertions.flatMap { (_, values) -> values })
                addAll(compared)
                addAll(AssertStatements.conditions(file))
            }
        val checks =
            assertions.map { (call, _) -> call.chain.start..call.chain.end } + AssertStatements.statements(file)
        val arguments = CallInputs.of(file, assertions, values, library)
        val inputs = arguments.filter { it in tokens.literals }
        return Compared(
            values.map(tokens::offsets),
            checks.map(tokens::offsets),
            CallInputs.names(tokens, values),
            inputs.map(tokens::offsets),
            CallInputs.names(tokens, arguments)
        )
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
    ): List<IntRange>? =
        when {
            AssertionSignatures.entry(call) -> {
                chained(call)
            }

            call.name in AbsentTexts.CONTAINS -> {
                call.arguments.drop(1).take(1)
            }

            call.name in EQUALITY || call.simpleName in CallInputs.EXPECTATIONS -> {
                call.arguments
            }

            asserted == null && !AssertionSignatures.assertion(call) -> {
                null
            }

            ABSENT.matches(call.simpleName) -> {
                emptyList()
            }

            else -> {
                function(file, call, asserted)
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

    private fun shell(file: SourceFile): Compared {
        val commands = file.shellTree.commands
        val all = commands.filter { it.statement.substitution == null }
        val compared =
            all.map { command ->
                val spans = command.arguments.map { it.range }
                when {
                    command.name.startsWith(ASSERT) -> {
                        val signature = AssertionSignatures.of(SHELL, command.name, testify = false)
                        signature.values(spans, null).let { it to it }
                    }

                    check(command, present = true, negated = command.statement.negated) -> {
                        listOf(command.start until command.end) to spans
                    }

                    else -> {
                        emptyList<IntRange>() to emptyList()
                    }
                }
            }
        val values = compared.flatMap { (values, _) -> values }
        val reads = CallInputs.expansions(file, compared.flatMap { (_, operands) -> operands })
        val checks =
            all
                .filter { it.name.startsWith(ASSERT) || it.name.startsWith(REFUTE) || check(it, present = false) }
                .map { it.start until it.end }
        val searches = all.filter { it.name == GREP }.map { it.start until it.end }.toSet()
        val arguments = CallInputs.shell(commands, values - searches)
        return Compared(
            values,
            checks,
            reads,
            CallInputs.quoted(file, arguments),
            CallInputs.expansions(file, arguments)
        )
    }

    private fun check(
        command: ShellCommand,
        present: Boolean,
        negated: Boolean = false
    ): Boolean {
        val words = command.words.map { it.value.orEmpty() }
        val name = command.name
        val grep = name == GREP && (!present || ("-v" !in words && !negated))
        val test = name in setOf("[", "[[", "test") && (!present || !AbsentTexts.absent(command))
        return test || grep
    }
}

private class Part(
    val text: String,
    private val rest: (PhraseIndex) -> List<String>
) {
    /** The parts of [text] that the test does not supply, or all of [text] when the [production] code spells it out. */
    fun compared(production: PhraseIndex): List<String> {
        val rest = rest(production)
        return if (rest == listOf(text) || !production.spells(text)) rest else listOf(text)
    }
}

private class Compared(
    val values: List<IntRange>,
    val checks: List<IntRange>,
    val reads: List<Read>,
    val inputs: List<IntRange>,
    val names: List<Read>
)

private fun Tokens.offsets(range: IntRange): IntRange = this[range.first].start until this[range.last].end

private class OuterTemplates(
    templates: List<Span>
) {
    private val outer = mutableListOf<Span>()
    private val starts: IntArray

    init {
        for (template in templates.distinct().sortedBy { it.start }) {
            if (outer.isEmpty() || template.start >= outer.last().end) outer += template
        }
        starts = IntArray(outer.size) { outer[it].start }
    }

    fun around(span: Span): Span? {
        val found = starts.binarySearch(span.start)
        val index = if (found >= 0) found else -found - 2
        return outer.getOrNull(index)?.takeIf { span.end <= it.end }
    }
}

internal class Ranges(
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

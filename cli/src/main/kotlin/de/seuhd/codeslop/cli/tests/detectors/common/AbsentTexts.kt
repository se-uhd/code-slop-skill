package de.seuhd.codeslop.cli.tests.detectors.common

import de.seuhd.codeslop.cli.catalog.Profile
import de.seuhd.codeslop.cli.lang.Call
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Token
import de.seuhd.codeslop.cli.lang.Tokens
import de.seuhd.codeslop.cli.lang.backward
import de.seuhd.codeslop.cli.lang.enclosing
import de.seuhd.codeslop.cli.lang.forward
import de.seuhd.codeslop.cli.lang.inside
import de.seuhd.codeslop.cli.lang.shell.ShellCommand
import de.seuhd.codeslop.cli.lang.word

internal object AbsentTexts {
    /** The Go functions that search their first argument for their second. */
    val CONTAINS = setOf("strings.Contains", "strings.HasPrefix", "strings.HasSuffix", "bytes.Contains")

    private val METHODS =
        setOf(
            "contains",
            "includes",
            "has",
            "startsWith",
            "endsWith",
            "hasPrefix",
            "hasSuffix",
            "startswith",
            "endswith"
        )
    private val BOOLEANS = mapOf("true" to true, "True" to true, "false" to false, "False" to false)
    private val RELATIONS = mapOf("==" to true, "===" to true, "!=" to false, "!==" to false)
    private val COUNT_LEFT =
        mapOf("==" to false, "===" to false, "<=" to false, "!=" to true, "!==" to true, ">" to true)
    private val COUNT_RIGHT =
        mapOf("==" to false, "===" to false, ">=" to false, "!=" to true, "!==" to true, "<" to true)
    private val TRUE = setOf("assertTrue", "assert", "ok", "XCTAssertTrue", "XCTAssert", "True", "Truef")
    private val FALSE =
        setOf("assertFalse", "XCTAssertFalse") + setOf("False", "Empty", "Zero").flatMap { listOf(it, it + "f") }
    private val EQUALITY =
        setOf("assertEquals", "assertEqual", "equal", "strictEqual", "deepEqual", "deepStrictEqual", "XCTAssertEqual") +
            setOf("Equal", "EqualValues", "Exactly", "Len").flatMap { listOf(it, it + "f") }
    private val MATCHERS =
        mapOf(
            "isTrue" to true,
            "toBeTruthy" to true,
            "isNotEmpty" to true,
            "isFalse" to false,
            "toBeFalsy" to false,
            "isEmpty" to false
        )
    private val EQUALITY_MATCHERS =
        setOf("toBe", "toEqual", "toStrictEqual", "isEqualTo", "hasSize", "toHaveLength", "toHaveCount")
    private val FAILURES = setOf("Error", "Errorf", "Fatal", "Fatalf")
    private val TESTING = setOf("T", "B", "F", "TB")
    private val HEADS = arrayOf("if", "else", "for", "switch", "select", "func", "go", "defer", "return", "case")
    private val SHELL = setOf("=", "==", "!=", "=~")
    private val POLARITIES =
        mapOf(
            emptyList<String>() to true,
            listOf("not") to false,
            listOf("isNotEmpty") to true,
            listOf("isEmpty") to false
        )
    private val COUNTS = setOf("size", "length", "count")

    /**
     * The character ranges of [file] that hold texts that its tests expect to be absent, which
     * `fragile-test` does not count. Such a text is the needle of a search or an operand of a comparison,
     * and the assertion passes when the text is missing.
     */
    fun of(
        file: SourceFile,
        testify: TestifyAssertions.Objects?,
        library: Profile.Queries = Profile.Queries.NONE
    ): List<IntRange> {
        val tokens = file.tokens
        val searches =
            file.calls.mapNotNull { call -> search(call, library)?.let { call.chain.start..call.chain.end to it } }
        val conditions = Conditions(tokens, searches.toMap())
        val statements = AssertStatements.conditions(file).map { it to true }
        return buildList {
            addAll(file.calls.flatMap { expected(file, it, testify, library) })
            addAll(statements)
            addAll(failures(file).mapNotNull { it.second }.distinct().map { it to false })
        }.flatMap { [range, value] -> conditions.absent(range, value) }
            .map { tokens[it.first].start until tokens[it.last].end }
    }

    /** Whether [call] searches a text, such as `strings.Contains`, `contains(x)`, or a method that [library] lists. */
    fun searches(
        call: Call,
        library: Profile.Queries
    ): Boolean = call.name in CONTAINS || call.simpleName in METHODS || library.searches(call.simpleName)

    /** Whether the shell test command [command], such as `[[ $output != *"x"* ]]`, passes when its text is missing. */
    fun absent(command: ShellCommand): Boolean {
        val operators = command.arguments.mapNotNull { it.value }.filter { it in SHELL }
        val negated = if (command.statement.negated) 1 else 0
        val negations = negated + command.words.count { it.value == "!" } + operators.filter { it == "!=" }.size
        return operators.size == 1 && negations % 2 == 1
    }

    private fun search(
        call: Call,
        library: Profile.Queries
    ): Search? {
        val rest = call.rest.map { it.name }
        val counted = rest.singleOrNull() in COUNTS
        val polarity = POLARITIES[rest]
        val arguments = call.arguments
        val needle =
            when {
                polarity == null && !counted -> {
                    null
                }

                call.name in CONTAINS -> {
                    arguments.getOrNull(1)
                }

                call.position > 0 && call.simpleName in METHODS -> {
                    arguments.firstOrNull()
                }

                library.searches(call.simpleName) && arguments.isNotEmpty() -> {
                    arguments.first().first..arguments.last().last
                }

                else -> {
                    null
                }
            }
        return needle?.let { Search(it, polarity) }
    }

    private fun expected(
        file: SourceFile,
        call: Call,
        testify: TestifyAssertions.Objects?,
        library: Profile.Queries
    ): List<Pair<IntRange, Boolean>> {
        val tokens = file.tokens
        val asserted = testify?.let { TestifyAssertions.arguments(file, call, it) }
        val arguments = asserted ?: call.arguments
        val conditions = arguments + listOfNotNull(call.link.lambda?.let(tokens::inside))
        val name = call.simpleName
        val values =
            when {
                AssertionSignatures.entry(call) -> call.arguments.take(1).map { it to matcher(tokens, call, library) }
                asserted == null && !AssertionSignatures.assertion(call) -> emptyList()
                name in TRUE -> conditions.map { it to true }
                name in FALSE -> conditions.map { it to false }
                name in EQUALITY -> equality(tokens, arguments.take(2))
                else -> emptyList()
            }
        return values.mapNotNull { [range, value] -> value?.let { range to it } }
    }

    private fun matcher(
        tokens: Tokens,
        entry: Call,
        library: Profile.Queries
    ): Boolean? {
        val matcher = entry.rest.firstOrNull { it.name != "not" } ?: return null
        val negated = entry.rest.takeWhile { it.name == "not" }.size % 2 == 1
        val argument =
            entry.chain
                .arguments(matcher)
                .singleOrNull()
                ?.takeIf { matcher.name in EQUALITY_MATCHERS }
        val present = true.takeIf { matcher.name in library.present }
        val value = MATCHERS[matcher.name] ?: present ?: argument?.let { boolean(tokens, it) }
        return value?.let { it != negated }
    }

    private fun equality(
        tokens: Tokens,
        values: List<IntRange>
    ): List<Pair<IntRange, Boolean?>> =
        values.indices.map { index -> values[index] to values.getOrNull(1 - index)?.let { boolean(tokens, it) } }

    private fun boolean(
        tokens: Tokens,
        range: IntRange
    ): Boolean? {
        val token = tokens[range.first]
        val count =
            token.text
                .toLongOrNull()
                ?.takeIf { token.kind == Token.Kind.NUMBER }
                ?.let { it != 0L }
        return (count ?: BOOLEANS[tokens.word(range.first)])?.takeIf { range.first == range.last }
    }

    /**
     * The token ranges of the calls in [file] that fail a Go test, such as `t.Errorf` on a `*testing.T`, each with the
     * condition of the enclosing `if`, or null outside an `if`.
     */
    fun failures(file: SourceFile): List<Pair<IntRange, IntRange?>> {
        val tokens = file.tokens
        val testers = testers(file)
        return file.calls
            .filter { call ->
                call.position == 1 && call.simpleName in FAILURES && call.chain.links[0].name in testers
            }.map { call ->
                val condition = tokens.enclosing(call.chain.start)?.let { condition(tokens, it) }
                call.chain.start..call.chain.end to condition
            }
    }

    private fun testers(file: SourceFile): Set<String> {
        val tokens = file.tokens
        return tokens.indices
            .filter { index ->
                tokens.isSymbol(index + 1, ".") && tokens.word(index + 2) in TESTING &&
                    tokens.word(index)?.let(file.imports::resolve) == "testing"
            }.mapNotNull { tokens.word(if (tokens.isSymbol(it - 1, "*")) it - 2 else it - 1) }
            .toSet()
    }

    private fun condition(
        tokens: Tokens,
        open: Int
    ): IntRange? {
        val head =
            tokens.backward(open - 1).firstOrNull {
                tokens.isWord(it, *HEADS) || tokens.isSymbol(it, "{") || tokens.isSymbol(it, "}")
            }
        val keyword = head?.takeIf { tokens.isWord(it, "if") } ?: return null
        val semicolon = tokens.forward(keyword + 1).takeWhile { it != open }.lastOrNull { tokens.isSymbol(it, ";") }
        return ((semicolon ?: keyword) + 1) until open
    }

    private class Conditions(
        private val tokens: Tokens,
        private val searches: Map<IntRange, Search>
    ) {
        private val python = tokens.file.language.id == "python"

        fun absent(
            condition: IntRange,
            expected: Boolean
        ): List<IntRange> = operands(condition).flatMap { texts(it, expected) }

        private fun operands(range: IntRange): List<IntRange> {
            val joins = top(range).filter(::join)
            return (listOf(range.first - 1) + joins).zip(joins + (range.last + 1)) { before, after ->
                (before + 1) until after
            }
        }

        private fun top(range: IntRange): List<Int> {
            val outer = tokens.enclosing(range.first)
            return range.filter { tokens.enclosing(it) == outer }
        }

        private fun join(index: Int): Boolean =
            tokens.isSymbol(index, "&&") || tokens.isSymbol(index, "||") ||
                (python && tokens.isWord(index, "and", "or"))

        private fun negation(index: Int): Boolean =
            tokens.isSymbol(index, "!") || (python && tokens.isWord(index, "not"))

        private fun texts(
            operand: IntRange,
            value: Boolean
        ): List<IntRange> {
            val negations = operand.takeWhile(::negation).size
            val compared = BOOLEANS[tokens.word(operand.last)]
            val required = compared?.let { relation(operand.last - 1)?.let { equal -> it == equal } }
            val range = (operand.first + negations)..(if (required == null) operand.last else operand.last - 2)
            val inner = value != (negations % 2 == 1)
            val expected = required?.let { inner == it } ?: inner
            return if (tokens.isSymbol(range.first, "(") && tokens.partner(range.first) == range.last) {
                absent(tokens.inside(range.first), expected)
            } else {
                check(range)?.takeIf { [_, present] -> present != expected }?.first.orEmpty()
            }
        }

        private fun check(range: IntRange): Pair<List<IntRange>, Boolean>? {
            val top = top(range)
            val comparison = top.firstNotNullOfOrNull(::relation)
            val membership = top.firstOrNull { tokens.isWord(it, "in") }
            val search = searches[range]
            return search?.present?.let { listOf(search.needle) to it }
                ?: counted(range, top)
                ?: comparison?.let { listOf(range) to it }
                ?: membership?.let { membership(range.first, it) }
        }

        private fun counted(
            range: IntRange,
            top: List<Int>
        ): Pair<List<IntRange>, Boolean>? {
            count(range)?.let { return listOf(it) to true }
            val zero = { index: Int -> tokens[index].kind == Token.Kind.NUMBER && tokens[index].text == "0" }
            return top.firstNotNullOfOrNull { index ->
                val operator = tokens[index].takeIf { it.kind == Token.Kind.SYMBOL }?.text
                val left = count(range.first until index)?.takeIf { index + 1 == range.last && zero(range.last) }
                val right = count((index + 1)..range.last)?.takeIf { index - 1 == range.first && zero(range.first) }
                left?.let { needle -> COUNT_LEFT[operator]?.let { listOf(needle) to it } }
                    ?: right?.let { needle -> COUNT_RIGHT[operator]?.let { listOf(needle) to it } }
            }
        }

        private fun count(range: IntRange): IntRange? {
            val length =
                tokens.isWord(range.first, "len") && tokens.isSymbol(range.first + 1, "(") &&
                    tokens.partner(range.first + 1) == range.last
            val search = searches[if (length) (range.first + 2) until range.last else range]
            return search?.takeIf { if (length) it.present == true else it.present == null }?.needle
        }

        private fun membership(
            first: Int,
            keyword: Int
        ): Pair<List<IntRange>, Boolean> {
            val negated = negation(keyword - 1)
            return listOf(first..(if (negated) keyword - 2 else keyword - 1)) to !negated
        }

        private fun relation(index: Int): Boolean? =
            RELATIONS[tokens.getOrNull(index)?.takeIf { it.kind == Token.Kind.SYMBOL }?.text]
    }
}

private class Search(
    val needle: IntRange,
    val present: Boolean?
)

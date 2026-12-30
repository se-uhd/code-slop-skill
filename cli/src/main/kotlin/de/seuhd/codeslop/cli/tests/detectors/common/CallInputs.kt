package de.seuhd.codeslop.cli.tests.detectors.common

import de.seuhd.codeslop.cli.catalog.Profile
import de.seuhd.codeslop.cli.lang.Call
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Token
import de.seuhd.codeslop.cli.lang.Tokens
import de.seuhd.codeslop.cli.lang.inside
import de.seuhd.codeslop.cli.lang.shell.ShellCommand
import de.seuhd.codeslop.cli.lang.word

internal object CallInputs {
    val EXPECTATIONS = setOf("andExpect", "andExpectAll")

    private val EXPANSION = Regex("""^"?\$\{?(\w+)}?"?$""")
    private val SHELL_VALUES = setOf("grep", "egrep", "fgrep", "rg", "printf", "echo")
    private const val QUOTES = "\"'"
    private val CLOSING = setOf(")", "]")
    private val ENTRIES = setOf("{", ",", "[")
    private val EXPECTED_F_STRINGS =
        setOf(
            "dedent",
            "textwrap.dedent",
            "cleandoc",
            "inspect.cleandoc",
            "re.search",
            "re.match",
            "re.fullmatch",
            "re.findall",
            "re.finditer"
        )
    private val BUILDERS =
        setOf(
            "fmt.Sprintf",
            "fmt.Sprint",
            "fmt.Sprintln",
            "fmt.Errorf",
            "errors.New",
            "byte",
            "string",
            "rune",
            "bytes",
            "str",
            "Buffer.from",
            "String.format",
            "format",
            "listOf",
            "setOf",
            "mapOf",
            "arrayOf",
            "mutableListOf",
            "mutableSetOf",
            "mutableMapOf",
            "listOfNotNull",
            "sequenceOf",
            "Pair",
            "Triple",
            "List.of",
            "Set.of",
            "Map.of",
            "Arrays.asList",
            "Regex",
            "Pattern.compile",
            "regexp.MustCompile",
            "regexp.Compile",
            "re.compile",
            "RegExp",
            "expect.stringContaining",
            "expect.stringMatching",
            "expect.objectContaining",
            "expect.arrayContaining"
        )

    /**
     * The inputs in [values] of [file]: each key, such as `"a"` in `row["a"]` and `{"a": 1}`, and each argument of a
     * call, except of a search of [library], of a value builder such as `listOf`, and of a call in the matcher of an
     * assertion chain of [assertions].
     */
    fun of(
        file: SourceFile,
        assertions: List<Pair<Call, List<IntRange>>>,
        values: List<IntRange>,
        library: Profile.Queries
    ): List<IntRange> {
        val within = Ranges(values)
        val calls = file.calls.filter { it.link.index in within }
        val searches = calls.filter { AbsentTexts.searches(it, library) }
        val expected =
            assertions.flatMap { [call, values] ->
                when {
                    call.simpleName in EXPECTATIONS -> values
                    AssertionSignatures.entry(call) -> values - call.arguments.toSet()
                    else -> emptyList()
                }
            } + searches.flatMap { needles(it, library) }
        val matched = Ranges(expected)
        return calls
            .filter { call -> call.link.index !in matched && call !in searches && call.name !in BUILDERS }
            .flatMap { call ->
                val arguments = call.arguments.map { unlabeled(file.tokens, it) }
                if (call.name in EXPECTED_F_STRINGS) arguments else arguments.flatMap { inputs(file.tokens, it) }
            } + keys(file.tokens, within)
    }

    private fun keys(
        tokens: Tokens,
        within: Ranges
    ): List<IntRange> {
        val inner = tokens.indices.filter { it in within }
        val lookups =
            inner
                .filter { it > 0 && tokens.isSymbol(it, "[") && tokens[it - 1].end == tokens[it].start }
                .filter { tokens.word(it - 1) != null || tokens[it - 1].text in CLOSING }
                .flatMap { tokens.literals.among(tokens.inside(it)) }
        val entries =
            tokens.literals.among(inner).filter { literal ->
                val start = if (prefix(tokens, literal.first - 1)) literal.first - 1 else literal.first
                tokens.isSymbol(literal.last + 1, ":") && ENTRIES.any { tokens.isSymbol(start - 1, it) }
            }
        return lookups + entries
    }

    private fun inputs(
        tokens: Tokens,
        argument: IntRange
    ): List<IntRange> {
        val literals = mutableListOf<IntRange>()
        var index = argument.first
        while (index <= argument.last) {
            val start = if (tokens.isWord(index, "f", "F") && prefix(tokens, index)) index + 1 else index
            if (tokens[start].kind != Token.Kind.STRING) return listOf(argument)
            literals += tokens.literals.of(start)
            index = literals.last().last + 1
        }
        return literals
    }

    private fun prefix(
        tokens: Tokens,
        index: Int
    ): Boolean = tokens.word(index) != null && tokens.getOrNull(index + 1)?.start == tokens[index].end

    /**
     * The arguments of the commands in the command substitutions inside [values], except commands that search or print,
     * such as `grep` and `echo`.
     */
    fun shell(
        commands: List<ShellCommand>,
        values: List<IntRange>
    ): List<IntRange> =
        commands
            .filter { command -> command.statement.substitution != null && values.any { command.start in it } }
            .filter { it.name !in SHELL_VALUES }
            .flatMap { command -> command.arguments.map { it.range } }

    /** The arguments among [arguments] of a shell file [file] that start with a quote, such as `"x y"`. */
    fun quoted(
        file: SourceFile,
        arguments: List<IntRange>
    ): List<IntRange> = arguments.filter { file.text[it.first] in QUOTES }

    /** The variable names of the arguments in the shell file [file] that expand one variable, such as `"$x"`. */
    fun expansions(
        file: SourceFile,
        arguments: List<IntRange>
    ): List<Read> =
        arguments.mapNotNull { span ->
            EXPANSION.matchEntire(file.text.substring(span))?.let { Read(it.groupValues[1], span.first) }
        }

    /** The words of the ranges among [ranges] that hold one word token each. */
    fun names(
        tokens: Tokens,
        ranges: List<IntRange>
    ): List<Read> =
        ranges
            .filter { it.first == it.last }
            .mapNotNull { range -> tokens.word(range.first)?.let { Read(it, tokens[range.first].start) } }

    private fun needles(
        search: Call,
        library: Profile.Queries
    ): List<IntRange> {
        val haystack =
            search.name in AbsentTexts.CONTAINS || (search.position == 0 && !library.searches(search.simpleName))
        return if (haystack) search.arguments.drop(1) else search.arguments
    }

    private fun unlabeled(
        tokens: Tokens,
        argument: IntRange
    ): IntRange {
        val labeled =
            tokens.word(argument.first) != null &&
                (tokens.isSymbol(argument.first + 1, "=") || tokens.isSymbol(argument.first + 1, ":"))
        return if (labeled) (argument.first + 2)..argument.last else argument
    }
}

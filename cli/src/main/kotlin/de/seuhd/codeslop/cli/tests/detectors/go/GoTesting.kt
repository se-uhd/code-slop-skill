package de.seuhd.codeslop.cli.tests.detectors.go

import de.seuhd.codeslop.cli.lang.Call
import de.seuhd.codeslop.cli.lang.Chain
import de.seuhd.codeslop.cli.lang.Expressions
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Token
import de.seuhd.codeslop.cli.lang.Tokens
import de.seuhd.codeslop.cli.lang.enclosing
import de.seuhd.codeslop.cli.lang.firstAfter
import de.seuhd.codeslop.cli.lang.forward
import de.seuhd.codeslop.cli.lang.group
import de.seuhd.codeslop.cli.lang.inside
import de.seuhd.codeslop.cli.lang.pair
import de.seuhd.codeslop.cli.lang.qualified
import de.seuhd.codeslop.cli.lang.word
import de.seuhd.codeslop.cli.tests.CallDetector
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.Finding
import de.seuhd.codeslop.cli.tests.PatternDetector
import de.seuhd.codeslop.cli.tests.ScanContext
import de.seuhd.codeslop.cli.tests.Severity
import de.seuhd.codeslop.cli.tests.detectors.common.ClockDetector

private const val PROFILE = "go/testing"

internal object GoFunctions {
    data class Function(
        val name: String,
        val start: Int,
        val parameters: List<IntRange>,
        val body: IntRange
    )

    private val LOGS = setOf("Log", "Logf", "Print", "Printf", "Println", "println", "print")
    private val PRINTS = setOf("Fprint", "Fprintf", "Fprintln")
    private val STREAMS = setOf("os . Stderr", "os . Stdout")

    private const val TYPE_WORDS = 2
    private const val TYPE_SPACES = 3

    fun functions(file: SourceFile): List<Function> {
        val tokens = file.tokens
        return tokens.indices
            .filter {
                tokens.isWord(it, "func") && tokens.getOrNull(it + 1)?.kind == Token.Kind.WORD &&
                    tokens.isSymbol(it + 2, "(")
            }.mapNotNull { start ->
                val close = tokens.pair(start + 2)?.last ?: return@mapNotNull null
                val open =
                    tokens
                        .firstAfter(close) { tokens.isSymbol(it, "{") || tokens.isWord(it, "func") }
                        ?.takeIf { tokens.isSymbol(it, "{") } ?: return@mapNotNull null
                Function(tokens[start + 1].text, start, tokens.arguments(start + 2), open..tokens.partner(open))
            }
    }

    fun tests(file: SourceFile): List<Function> = functions(file).filter { it.name.startsWith("Test") }

    fun testingT(
        file: SourceFile,
        parameter: IntRange
    ): Boolean {
        val tokens = file.tokens
        val words = parameter.filter { tokens[it].kind == Token.Kind.WORD }.map { tokens[it].text }
        val type = parameter.dropWhile { !tokens.isSymbol(it, "*") }
        val rendered = tokens.render(type.firstOrNull()?.let { it..parameter.last } ?: IntRange.EMPTY)
        val named = words.size == TYPE_WORDS || words.size == TYPE_WORDS + 1
        return named && rendered.endsWith(". T") && rendered.count { it == ' ' } == TYPE_SPACES &&
            file.imports.resolve(words[words.size - TYPE_WORDS]) == "testing"
    }

    fun parameterName(
        file: SourceFile,
        function: Function
    ): String? =
        function.parameters
            .singleOrNull()
            ?.takeIf {
                testingT(file, it) && file.tokens[it.first].kind == Token.Kind.WORD
            }?.let {
                file.tokens[it.first].text
            }

    /** Whether the statements of [body] only log, with a bare `return` among them where [returns] allows it. */
    fun logsOnly(
        file: SourceFile,
        body: IntRange,
        returns: Boolean = false
    ): Boolean {
        val tokens = file.tokens
        val statements =
            generateSequence(body.first) { index -> (Chain.at(tokens, index)?.end ?: index) + 1 }
                .takeWhile { it <= body.last }
                .filterNot { tokens.isSymbol(it, ";") }
                .toList()
        val bare = statements.filter { returns && bareReturn(tokens, it, body.last) }.toSet()
        val chains = statements.filter { it !in bare }.map { Chain.at(tokens, it) }
        return chains.isNotEmpty() && chains.all { it != null && logs(it) }
    }

    private fun bareReturn(
        tokens: Tokens,
        index: Int,
        last: Int
    ): Boolean =
        tokens.isWord(index, "return") &&
            (index == last || tokens.line(index + 1) != tokens.line(index) || tokens.isSymbol(index + 1, ";"))

    private fun logs(chain: Chain): Boolean {
        val last = chain.links.last()
        val printed =
            last.name in PRINTS && chain.arguments(last).firstOrNull()?.let { chain.tokens.render(it) } in STREAMS
        return last.called && (last.name in LOGS || printed) && chain.links.size <= 2
    }

    fun logs(call: Call): Boolean = call.position == call.chain.links.size - 1 && logs(call.chain)
}

internal object GoIfs {
    /** The opening brace of the body of the `if` or `else if` at [start], past a composite literal in its head. */
    fun ifBody(
        tokens: Tokens,
        start: Int
    ): Int? = tokens.forward(start + 1).firstOrNull { opensBody(tokens, it) }

    private fun opensBody(
        tokens: Tokens,
        open: Int
    ): Boolean {
        val next = tokens.group(open).last + 1
        return tokens.isSymbol(open, "{") &&
            (
                next == tokens.size || tokens.line(next) != tokens.line(next - 1) || tokens.isWord(next, "else") ||
                    tokens.isSymbol(next, "}") || tokens.isSymbol(next, ")")
            )
    }

    /** The condition of the `if` at [start] with the body at [open], without an init statement before `;`. */
    fun condition(
        tokens: Tokens,
        start: Int,
        open: Int
    ): IntRange {
        val semicolon = tokens.forward(start + 1).takeWhile { it < open }.lastOrNull { tokens.isSymbol(it, ";") }
        return ((semicolon ?: start) + 1) until open
    }
}

internal object GoTime {
    /** Whether [file] imports the package [path] with a dot, so that it uses names such as `Sleep` unqualified. */
    fun dotImported(
        file: SourceFile,
        path: String
    ): Boolean {
        val tokens = file.tokens
        return file.imports.statements.any { tokens.isSymbol(it, ".") && tokens.getOrNull(it + 1)?.text == path }
    }

    /** The name of the `time` function that [call] calls, such as `Sleep`, also after a dot import. */
    fun time(
        file: SourceFile,
        call: Call
    ): String? =
        when (call.position) {
            1 if call.name.startsWith("time.") -> call.simpleName
            0 if dotImported(file, "time") -> call.simpleName
            else -> null
        }
}

/** `undiscovered-test`: a function that go test does not run, because it does not match `func TestX(t *testing.T)`. */
class GoTestSignature : Detector {
    override val rule = "undiscovered-test"
    override val profile = PROFILE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> {
        val tokens = file.tokens
        val functions = GoFunctions.functions(file)
        val uses =
            tokens.indices
                .mapNotNull { tokens.word(it) }
                .groupingBy { it }
                .eachCount()
        return functions
            .filter { it.name != "TestMain" }
            .mapNotNull { function ->
                val name = function.name
                val lowercase =
                    name.startsWith("Test") && name.length > "Test".length && name["Test".length].isLowerCase()
                val signature =
                    function.parameters.size == 1 && GoFunctions.testingT(file, function.parameters.single())
                val unused = uses[name] == 1
                when {
                    lowercase -> "go test does not run $name, because a lowercase letter follows Test."

                    name.startsWith(
                        "Test"
                    ) && !signature -> "go test does not run $name, because it does not take a *testing.T."

                    name.startsWith(
                        "test"
                    ) && signature && unused -> "go test does not run $name, because it does not start with Test."

                    else -> null
                }?.let { Finding(tokens.line(function.start), it) }
            }
    }
}

/** `skip-without-reason`: `Skip`, `Skipf`, or `SkipNow` without a reason. */
class GoSkipWithoutReason : CallDetector("skip-without-reason", PROFILE, "A skip without a reason. Pass the reason.") {
    override fun matches(
        file: SourceFile,
        call: Call
    ): Boolean {
        val tokens = file.tokens
        val blank =
            call.arguments.all {
                it.count() == 1 && tokens[it.first].kind == Token.Kind.STRING &&
                    tokens[it.first].text.isBlank()
            }
        return call.simpleName in setOf("Skip", "SkipNow", "Skipf") && call.position > 0 && blank
    }
}

/**
 * `logs-instead-of-failing`: an `if` with branches that only log, and a test that logs and never fails. A probe that
 * plain `go test` does not build, such as one under `//go:build e2e`, is exempt.
 */
class GoLogInsteadOfFailure : Detector {
    override val rule = "logs-instead-of-failing"
    override val profile = PROFILE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> =
        if (GoBuild.excluded(file)) {
            emptyList()
        } else {
            logOnlyIfs(file) +
                logOnlyTests(file)
        }

    private fun logOnlyIfs(file: SourceFile): List<Finding> {
        val tokens = file.tokens
        val main = GoFunctions.functions(file).filter { it.name == "TestMain" }.map { it.body }
        return tokens.indices
            .filter {
                tokens.isWord(it, "if") && !tokens.isWord(it - 1, "else") &&
                    main.none { body -> it in body }
            }.filter { start ->
                val branches = branches(file, start)
                val returns = branches.size == 1 && errorCheck(file, start)
                branches.all { it != null && GoFunctions.logsOnly(file, it, returns) }
            }.map {
                Finding(
                    tokens.line(it),
                    "The if only logs, so the test passes in the case that it checks. Fail the test instead of logging."
                )
            }
    }

    private fun branches(
        file: SourceFile,
        start: Int
    ): List<IntRange?> {
        val tokens = file.tokens
        val bodies = mutableListOf<IntRange?>()
        var index: Int? = start
        while (index != null) {
            val body = GoIfs.ifBody(tokens, index)?.let { tokens.pair(it) }
            bodies += body?.let { tokens.inside(it.first) }
            index = body?.last?.plus(1)?.takeIf { tokens.isWord(it, "else") }
        }
        return bodies
    }

    private fun errorCheck(
        file: SourceFile,
        start: Int
    ): Boolean {
        val tokens = file.tokens
        val condition = GoIfs.ifBody(tokens, start)?.let { GoIfs.condition(tokens, start, it).toList() }.orEmpty()
        val operand = condition.dropLast(2)
        val name = operand.lastOrNull()?.let { tokens.word(it) }.orEmpty()
        val selector = operand.all { tokens[it].kind == Token.Kind.WORD || tokens.isSymbol(it, ".") }
        val nil = condition.takeLast(2).map { tokens[it].text } == listOf("!=", "nil")
        return operand.isNotEmpty() && selector && nil && ERROR.matches(name)
    }

    private fun logOnlyTests(file: SourceFile): List<Finding> {
        val tokens = file.tokens
        val tests = GoFunctions.tests(file).filter { it.name != "TestMain" }
        val owner = IntArray(tokens.size) { -1 }
        tests.forEachIndexed { id, test -> test.body.forEach { owner[it] = id } }
        val calls = file.calls.filter { owner[it.link.index] >= 0 }.groupBy { owner[it.link.index] }
        return tests.mapIndexedNotNull { id, function ->
            val name = GoFunctions.parameterName(file, function) ?: "t"
            val inside = calls[id].orEmpty()
            val logs = inside.any { GoFunctions.logs(it) }
            val fails =
                inside.any { call ->
                    val root =
                        call.chain.links
                            .first()
                            .name
                    (root == name && call.simpleName in FAILURES) || file.imports.resolve(root).startsWith(TESTIFY)
                } ||
                    function.body.any {
                        tokens.isWord(it, name) && (tokens.isSymbol(it - 1, "(") || tokens.isSymbol(it - 1, ","))
                    }
            if (logs && !fails) {
                Finding(tokens.line(function.start), "${function.name} logs but never fails, so it cannot catch a bug.")
            } else {
                null
            }
        }
    }

    private companion object {
        private val FAILURES =
            setOf("Error", "Errorf", "Fatal", "Fatalf", "Fail", "FailNow", "Skip", "Skipf", "SkipNow")
        private val ERROR = Regex("""^(?:err\w*|\w*Err(?:or)?)$""")
        const val TESTIFY = "github.com/stretchr/testify/"
    }
}

/**
 * `fixed-sleep`: a fixed sleep outside a polling loop, in a file that plain `go test` builds. A sleep is `time.Sleep`,
 * also as a function value or after a dot import. A bare receive from `time.After`, `time.Tick`, or the channel of a
 * new timer or ticker is a sleep too, alone or as the only case of a `select`.
 */
class GoSleep : Detector {
    override val rule = "fixed-sleep"
    override val profile = PROFILE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> {
        if (GoBuild.excluded(file)) return emptyList()
        val tokens = file.tokens
        val sleepers = sleepers(tokens)
        return file.calls
            .filter { call ->
                val name = GoTime.time(file, call)
                val channel =
                    call.chain.links
                        .getOrNull(call.position + 1)
                        ?.name == "C"
                val receives =
                    (name in setOf("After", "Tick") && call.rest.isEmpty()) ||
                        (name in setOf("NewTimer", "NewTicker") && channel)
                val value = call.position == 0 && call.simpleName in sleepers
                (name == "Sleep" || value || (receives && received(tokens, call.chain.start))) &&
                    !file.loops.polling(tokens[call.link.index].start)
            }.map {
                Finding(
                    it.line,
                    "A fixed sleep makes the test slow and flaky. Wait for the event, or poll with a deadline."
                )
            }.distinct()
    }

    private fun received(
        tokens: Tokens,
        start: Int
    ): Boolean {
        val select =
            tokens.enclosing(start - 2)?.takeIf { tokens.isSymbol(it, "{") && tokens.isWord(it - 1, "select") }
        val cases =
            select?.let { body ->
                tokens
                    .forward(
                        body + 1
                    ).takeWhile { it < tokens.partner(body) }
                    .count { tokens.isWord(it, "case", "default") }
            }
        return tokens.isSymbol(start - 1, "<-") && (!tokens.isWord(start - 2, "case") || cases == 1)
    }

    private fun sleepers(tokens: Tokens): Set<String> =
        tokens.indices
            .filter { tokens.isSymbol(it, ":=") || tokens.isSymbol(it, "=") }
            .filter { assign ->
                val value = tokens.qualified(assign + 1)
                value.map { tokens[it].text } == listOf("time", "Sleep") && !tokens.isSymbol(value.last() + 1, "(")
            }.mapNotNull { tokens.word(it - 1) }
            .toSet()
}

/**
 * `sets-unit-configuration`: the test sets a timing field of the code under test, not a variable of its own. The name
 * of a timing field ends with timeout, wait, delay, or interval in any case, optionally followed by a unit such as
 * `Ms`. The field is unexported, or it is an exported field of an unexported field with any name, such as `Timeout` in
 * `s.client.Timeout`.
 */
class GoTimingField :
    PatternDetector(
        "sets-unit-configuration",
        PROFILE,
        """^[ \t]*(?:\w+\.)*(?:\w+\.(?=[a-z])\w+\.(?=[A-Z])|(?=[a-z]))\w*?(?i:timeout|wait|delay|interval)""" +
            """(?:Ms|MS|Millis|Sec|Secs|Seconds|Duration|Nanos|Ns)?[ \t]*=[^=]""",
        "The test sets a timing value of the code under test, so deleting it from the production code goes " +
            "unnoticed. Test the default, or inject a clock."
    ) {
    override fun accept(
        file: SourceFile,
        match: MatchResult
    ): Boolean {
        val name = match.value.substringBefore('=').trim()
        val declared =
            '.' !in name &&
                (
                    Regex(
                        """\b(?:var|const)\s+${Regex.escape(name)}\b|\b${Regex.escape(name)}\s*:="""
                    ).containsMatchIn(file.code) ||
                        inDeclarationBlock(file, match.range.first)
                )
        return !declared && !passedOn(file, name.substringBefore('.'), match.range.first)
    }

    private fun passedOn(
        file: SourceFile,
        root: String,
        offset: Int
    ): Boolean {
        val tokens = file.tokens
        val index = tokens.indexAt(offset)
        val body = GoFunctions.functions(file).firstOrNull { index in it.body }?.body ?: return false
        return built(tokens, body, root) && passed(tokens, body, root)
    }

    private fun built(
        tokens: Tokens,
        body: IntRange,
        root: String
    ): Boolean =
        body.any { at ->
            val literal = (at + 2).let { if (tokens.isSymbol(it, "&")) it + 1 else it }
            val type = tokens.qualified(literal).lastOrNull()
            val composite = type != null && tokens.isSymbol(type + 1, "{")
            (tokens.isWord(at, root) && tokens.isSymbol(at + 1, ":=") && composite) ||
                (tokens.isWord(at, "var") && tokens.isWord(at + 1, root) && !tokens.isSymbol(at + 2, "="))
        }

    private fun passed(
        tokens: Tokens,
        body: IntRange,
        root: String
    ): Boolean =
        body.any { at ->
            val start = if (tokens.isSymbol(at - 1, "&")) at - 1 else at
            tokens.isWord(at, root) && (tokens.isSymbol(start - 1, "(") || tokens.isSymbol(start - 1, ",")) &&
                (tokens.isSymbol(at + 1, ")") || tokens.isSymbol(at + 1, ","))
        }

    private fun inDeclarationBlock(
        file: SourceFile,
        offset: Int
    ): Boolean {
        val tokens = file.tokens
        val open = tokens.enclosing(tokens.indexAt(offset))
        return open != null && tokens.isSymbol(open, "(") && tokens.isWord(open - 1, "var", "const")
    }
}

/** `compares-error-by-text`: a sentinel error compared by its text. */
class GoSentinelText :
    PatternDetector(
        "compares-error-by-text",
        PROFILE,
        """strings\.(?:Contains|HasPrefix|HasSuffix)\(\s*\w+\.Error\(\)\s*,\s*[\w.]+\.Error\(\)\s*\)|""" +
            """\.Error\(\)\s*[!=]=\s*[\w.]+\.Error\(\)""",
        "The test compares a sentinel error by its text, so wrapping with %v instead of %w passes. Use errors.Is."
    )

/**
 * `always-passing-test`: an `if` whose condition never holds, because it compares a value with itself. Such a condition
 * is `x != x`, also after an init statement, or the negation of `reflect.DeepEqual(x, x)` or of another function that
 * compares two values, such as `bytes.Equal`.
 */
class GoTrivialComparison : Detector {
    override val rule = "always-passing-test"
    override val profile = PROFILE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> {
        val tokens = file.tokens
        val calls = file.calls.groupBy { it.chain.start }
        return tokens.indices
            .filter { tokens.isWord(it, "if") }
            .filter { start ->
                val open = GoIfs.ifBody(tokens, start)
                open != null && never(tokens, calls, GoIfs.condition(tokens, start, open))
            }.map { Finding(tokens.line(it), "The condition compares a value with itself, so the check never fails.") }
    }

    private fun never(
        tokens: Tokens,
        calls: Map<Int, List<Call>>,
        condition: IntRange
    ): Boolean {
        if (condition.isEmpty()) return false
        val unequal =
            tokens.forward(condition.first).takeWhile { it <= condition.last }.filter { tokens.isSymbol(it, "!=") }
        val compared = unequal.singleOrNull()
        val negated = tokens.isSymbol(condition.first, "!")
        val call = if (negated) calls[condition.first + 1]?.firstOrNull() else null
        val arguments = call?.takeIf { it.chain.end == condition.last && it.name in EQUALITY }?.arguments.orEmpty()
        return (
            compared != null &&
                Expressions.same(tokens, condition.first until compared, (compared + 1)..condition.last)
        ) ||
            (arguments.size == 2 && Expressions.same(tokens, arguments[0], arguments[1]))
    }

    private companion object {
        private val EQUALITY =
            setOf("reflect.DeepEqual", "errors.Is", "bytes.Equal", "slices.Equal", "maps.Equal", "cmp.Equal")
    }
}

/** `uncontrolled-clock-or-locale`: the wall clock. */
class GoClock :
    ClockDetector(
        PROFILE,
        """\btime\.Now\(\)""",
        "The test reads the wall clock."
    )

/** `double-discards-needed-data`: a fake logger that drops the fields of a log call. */
class GoLossyFakeLogger :
    PatternDetector(
        "double-discards-needed-data",
        PROFILE,
        """func\s*\([^)]*\)\s*(?:Log|Debug|Info|Warn|Error)\w*\(\s*\w+\s+string\s*,\s*_\s+\.\.\.""",
        "The fake drops the fields of a log call, so a rule about the fields cannot be tested.",
        Severity.CANDIDATE
    )

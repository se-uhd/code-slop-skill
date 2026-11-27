package de.seuhd.codeslop.cli.tests.detectors.go

import de.seuhd.codeslop.cli.lang.Call
import de.seuhd.codeslop.cli.lang.Chain
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Token
import de.seuhd.codeslop.cli.lang.Tokens
import de.seuhd.codeslop.cli.lang.firstAfter
import de.seuhd.codeslop.cli.lang.forward
import de.seuhd.codeslop.cli.lang.group
import de.seuhd.codeslop.cli.lang.inside
import de.seuhd.codeslop.cli.lang.pair
import de.seuhd.codeslop.cli.tests.CallDetector
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.Hit
import de.seuhd.codeslop.cli.tests.PatternDetector
import de.seuhd.codeslop.cli.tests.ScanContext
import de.seuhd.codeslop.cli.tests.Severity

private const val PROFILE = "go/testing"

/** The functions of a Go file: the top-level functions with their parameters and bodies, and the build tags. */
internal object GoFunctions {
    data class Function(
        val name: String,
        /** The index of `func`. */
        val start: Int,
        val parameters: List<IntRange>,
        /** The index range of the body from `{` to `}`. */
        val body: IntRange
    )

    private val LOGS = setOf("Log", "Logf", "Print", "Printf", "Println", "println", "print")

    /** The words of `testing.T` and the spaces of the rendered `* testing . T`. */
    private const val TYPE_WORDS = 2
    private const val TYPE_SPACES = 3

    /** Whether the file has a build tag that exempts it from [rule], such as a probe or an end-to-end test. */
    fun tagged(
        file: SourceFile,
        context: ScanContext,
        rule: String
    ): Boolean {
        val tags = context.ruleConfig(rule).strings("go-build-tags") ?: listOf("e2e", "integration", "probe", "smoke")
        val buildLine = file.lines.firstOrNull { it.startsWith("//go:build") }.orEmpty()
        return tags.any { Regex("""\b${Regex.escape(it)}\b""").containsMatchIn(buildLine) }
    }

    /** The top-level functions, without methods. */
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

    /** Whether [parameter] is a `*testing.T` under any import name of `testing`, with or without a name. */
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

    /** The name of the `*testing.T` parameter of [function], or null. */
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

    /** Whether the statements of [body], the inside of braces, are all calls that log or print. */
    fun logsOnly(
        file: SourceFile,
        body: IntRange
    ): Boolean {
        val tokens = file.tokens
        var index = body.first
        var logs = false
        var other = false
        while (!other && index <= body.last) {
            val chain = if (tokens.isSymbol(index, ";")) null else Chain.at(tokens, index)
            val last = chain?.links?.last()
            val logged = last != null && last.name in LOGS && last.called && chain.links.size <= 2
            other = !tokens.isSymbol(index, ";") && !logged
            logs = logs || logged
            index = (chain?.end ?: index) + 1
        }
        return logs && !other
    }

    /** Whether [call] logs or prints. */
    fun logs(call: Call): Boolean = call.simpleName in LOGS && call.chain.links.size <= 2
}

/** N2: go test does not run a function whose name or signature does not match. */
class GoTestSignature : Detector {
    override val rule = "N2"
    override val profile = PROFILE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Hit> {
        val tokens = file.tokens
        val functions = GoFunctions.functions(file)
        return functions
            .filter { it.name != "TestMain" }
            .mapNotNull { function ->
                val name = function.name
                val lowercase =
                    name.startsWith("Test") && name.length > "Test".length && name["Test".length].isLowerCase()
                val signature =
                    function.parameters.size == 1 && GoFunctions.testingT(file, function.parameters.single())
                val unused = tokens.indices.count { tokens.isWord(it, name) } == 1
                when {
                    lowercase -> "go test does not run $name, because a lowercase letter follows Test."

                    name.startsWith(
                        "Test"
                    ) && !signature -> "go test does not run $name, because it does not take a *testing.T."

                    name.startsWith(
                        "test"
                    ) && signature && unused -> "go test does not run $name, because it does not start with Test."

                    else -> null
                }?.let { Hit(tokens.line(function.start), it) }
            }
    }
}

/** N5: a skip without a reason. */
class GoSkipWithoutReason : CallDetector("N5", PROFILE, "A skip without a reason. Pass the reason.") {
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

/** T3c: an `if` whose branches only log, and a test that logs and never fails. Probes under a build tag are exempt. */
class GoLogInsteadOfFailure : Detector {
    override val rule = "T3c"
    override val profile = PROFILE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Hit> = if (GoFunctions.tagged(file, context, rule)) emptyList() else logOnlyIfs(file) + logOnlyTests(file)

    private fun logOnlyIfs(file: SourceFile): List<Hit> {
        val tokens = file.tokens
        return tokens.indices
            .filter { tokens.isWord(it, "if") && !tokens.isWord(it - 1, "else") }
            .filter { start ->
                branches(file, start).all { it != null && GoFunctions.logsOnly(file, it) }
            }.map { Hit(tokens.line(it), "The if only logs, so the test passes in the case it checks. Fail.") }
    }

    /** The insides of the branches of the `if` at [start], with null for a branch whose body is not found. */
    private fun branches(
        file: SourceFile,
        start: Int
    ): List<IntRange?> {
        val tokens = file.tokens
        val bodies = mutableListOf<IntRange?>()
        var index: Int? = start
        while (index != null) {
            val body = tokens.forward(index + 1).firstOrNull { opensBody(tokens, it) }?.let { tokens.pair(it) }
            bodies += body?.let { tokens.inside(it.first) }
            index =
                body?.last?.takeIf { tokens.isWord(it + 1, "else") }?.let { close ->
                    if (tokens.isWord(close + 2, "if")) close + 2 else close + 1
                }
        }
        return bodies
    }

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

    private fun logOnlyTests(file: SourceFile): List<Hit> {
        val tokens = file.tokens
        return GoFunctions.tests(file).mapNotNull { function ->
            val name = GoFunctions.parameterName(file, function) ?: "t"
            val calls = file.calls.filter { it.link.index in function.body }
            val logs = calls.any { GoFunctions.logs(it) }
            val fails =
                calls.any { call ->
                    (
                        call.chain.links
                            .first()
                            .name == name && call.simpleName in FAILURES
                    ) ||
                        file.imports
                            .resolve(
                                call.chain.links
                                    .first()
                                    .name
                            ).startsWith(TESTIFY)
                } ||
                    function.body.any {
                        tokens.isWord(it, name) &&
                            (tokens.isSymbol(it - 1, "(") || tokens.isSymbol(it - 1, ","))
                    }
            if (logs &&
                !fails
            ) {
                Hit(tokens.line(function.start), "${function.name} logs but never fails, so it cannot catch a bug.")
            } else {
                null
            }
        }
    }

    private companion object {
        private val FAILURES =
            setOf("Error", "Errorf", "Fatal", "Fatalf", "Fail", "FailNow", "Skip", "Skipf", "SkipNow")
        const val TESTIFY = "github.com/stretchr/testify/"
    }
}

/** I5: a fixed sleep or a bare `<-time.After(...)` in a unit test, outside a polling loop. */
class GoSleep :
    CallDetector(
        "I5",
        PROFILE,
        "A fixed sleep makes the test slow and flaky. Wait for the event, or poll with a deadline."
    ) {
    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Hit> = if (GoFunctions.tagged(file, context, rule)) emptyList() else super.detect(file, context)

    override fun matches(
        file: SourceFile,
        call: Call
    ): Boolean {
        val tokens = file.tokens
        val start = call.chain.start
        val receive = tokens.isSymbol(start - 1, "<-") && !tokens.isWord(start - 2, "case")
        val sleeps = call.name == "time.Sleep" || (call.name == "time.After" && receive)
        return sleeps && !file.loops.polling(tokens[call.link.index].start)
    }
}

/** T1b: the test sets a timing value of the code under test, but not a variable of its own. */
class GoTimingField :
    PatternDetector(
        "T1b",
        PROFILE,
        """^[ \t]*(?:[\w.]*\.http\.Timeout|(?:\w+\.)*[a-z]\w*(?:Timeout|Wait)\w*)[ \t]*=[^=]""",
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
        return !declared
    }

    private fun inDeclarationBlock(
        file: SourceFile,
        offset: Int
    ): Boolean {
        val open = file.code.lastIndexOf('(', offset)
        val head = if (open < 0) "" else file.codeLines[file.lineOf(open) - 1].trim()
        return (head.startsWith("var") || head.startsWith("const")) && file.closing(open) > offset
    }
}

/** I1c: a sentinel error compared by its text. */
class GoSentinelText :
    PatternDetector(
        "I1c",
        PROFILE,
        """strings\.(?:Contains|HasPrefix|HasSuffix)\(\s*\w+\.Error\(\)\s*,\s*[\w.]+\.Error\(\)\s*\)|""" +
            """\.Error\(\)\s*[!=]=\s*[\w.]+\.Error\(\)""",
        "The test compares a sentinel error by its text, so wrapping with %v instead of %w passes. Use errors.Is."
    )

/** T3: a comparison of a value with itself. */
class GoTrivialComparison :
    PatternDetector(
        "T3",
        PROFILE,
        """\bif\s+([\w.]+)\s*!=\s*\1\s*\{""",
        "The condition compares a value with itself, so the check never fails."
    )

/** F2: the wall clock. */
class GoClock :
    PatternDetector("F2", PROFILE, """\btime\.Now\(\)""", "The test reads the wall clock.", Severity.CANDIDATE)

/** T9: a fake logger that drops the fields of a log call. */
class GoLossyFakeLogger :
    PatternDetector(
        "T9",
        PROFILE,
        """func\s*\([^)]*\)\s*(?:Log|Debug|Info|Warn|Error)\w*\(\s*\w+\s+string\s*,\s*_\s+\.\.\.""",
        "The fake drops the fields of a log call, so a rule about the fields cannot be tested.",
        Severity.CANDIDATE
    )

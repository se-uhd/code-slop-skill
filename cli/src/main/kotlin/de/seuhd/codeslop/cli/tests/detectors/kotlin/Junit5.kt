package de.seuhd.codeslop.cli.tests.detectors.kotlin

import de.seuhd.codeslop.cli.check.Reasons
import de.seuhd.codeslop.cli.lang.Call
import de.seuhd.codeslop.cli.lang.Chain
import de.seuhd.codeslop.cli.lang.Expressions
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Token
import de.seuhd.codeslop.cli.lang.Tokens
import de.seuhd.codeslop.cli.lang.firstAfter
import de.seuhd.codeslop.cli.lang.forward
import de.seuhd.codeslop.cli.lang.inside
import de.seuhd.codeslop.cli.lang.neverNull
import de.seuhd.codeslop.cli.lang.pair
import de.seuhd.codeslop.cli.lang.size
import de.seuhd.codeslop.cli.lang.statementEnd
import de.seuhd.codeslop.cli.lang.word
import de.seuhd.codeslop.cli.tests.CallDetector
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.DetectorIssue
import de.seuhd.codeslop.cli.tests.ScanContext
import de.seuhd.codeslop.cli.tests.Severity
import de.seuhd.codeslop.cli.tests.SkipDetector

private const val PROFILE = "kotlin/junit5"
private val JUNIT = arrayOf("org.junit.", "kotlin.test.")

/**
 * `neverfail-test`: JUnit skips a test function that returns a value, such as an expression body that ends with
 * an AssertJ chain. It also skips a private test function and the tests of an inner class without `@Nested`.
 */
class Junit5RejectedTest : Detector {
    override val rule = "neverfail-test"
    override val profile = PROFILE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<DetectorIssue> {
        val tokens = file.tokens
        val annotations = Kotlin.annotations(file)
        val functions =
            TestFunctions
                .of(file, annotations)
                .mapNotNull { [annotation, function] ->
                    when {
                        TestReturns.of(file, function) == TestReturns.Kind.VALUE -> {
                            DetectorIssue(tokens.line(function), MESSAGE)
                        }

                        Kotlin.modified(tokens, annotation.end, function, "private") -> {
                            DetectorIssue(tokens.line(function), PRIVATE)
                        }

                        else -> {
                            null
                        }
                    }
                }
        val nested =
            annotations
                .filter {
                    it.of(
                        setOf("Nested"),
                        *JUNIT
                    )
                }.mapNotNull { Kotlin.declaration(file, it.end) }
        val inner =
            tokens.indices
                .filter { tokens.isWord(it, "inner") && tokens.isWord(it + 1, "class") && it !in nested }
                .filter { index -> testsIn(file, index, annotations) }
                .map { DetectorIssue(tokens.line(it), INNER) }
        return (functions + inner).sortedBy { it.line }
    }

    private fun testsIn(
        file: SourceFile,
        inner: Int,
        annotations: List<Annotation>
    ): Boolean {
        val tokens = file.tokens
        val body = tokens.forward(inner + 2).firstOrNull { tokens.isSymbol(it, "{") || tokens.isSymbol(it, "}") }
        val range = body?.takeIf { tokens.isSymbol(it, "{") }?.let { tokens.inside(it) } ?: return false
        return annotations.any { it.at in range && it.of(TestFunctions.TESTS, *JUNIT) }
    }

    private companion object {
        const val MESSAGE =
            "JUnit does not run a test function that returns a value. Write a block body, or end it with Unit."
        const val PRIVATE = "JUnit does not run a private test function. Remove private."
        const val INNER = "JUnit does not run the tests of an inner class without @Nested. Add @Nested."
    }
}

/**
 * `neverfail-test` as a warning: a test function with an expression body that ends with a call of unknown
 * return type, such as a test helper. JUnit runs the test only if the call returns Unit.
 */
class Junit5UnknownReturn : Detector {
    override val rule = "neverfail-test"
    override val profile = PROFILE
    override val severity = Severity.WARNING

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<DetectorIssue> =
        TestFunctions
            .of(file, Kotlin.annotations(file))
            .filter { [_, function] -> TestReturns.of(file, function) == TestReturns.Kind.UNKNOWN }
            .map { [_, function] -> DetectorIssue(file.tokens.line(function), MESSAGE) }

    private companion object {
        const val MESSAGE =
            "JUnit runs the test only if its expression body returns Unit. Write a block body, or end it with Unit."
    }
}

internal object TestFunctions {
    val TESTS = setOf("Test", "ParameterizedTest", "RepeatedTest")

    /** The JUnit and kotlin.test test functions in [file], each with its first test annotation. */
    fun of(
        file: SourceFile,
        annotations: List<Annotation>
    ): List<Pair<Annotation, Int>> =
        annotations
            .filter { it.of(TESTS, *JUNIT) }
            .mapNotNull { annotation -> Kotlin.function(file, annotation.end)?.let { annotation to it } }
            .distinctBy { it.second }
}

internal object TestReturns {
    enum class Kind { UNIT, VALUE, UNKNOWN }

    private val SCOPES =
        setOf(
            "run",
            "with",
            "let",
            "use",
            "synchronized",
            "withLock",
            "runBlocking",
            "coroutineScope",
            "supervisorScope",
            "withContext",
            "withTimeout"
        )
    private val UNIT_ASSERTIONS =
        setOf(
            "assertEquals",
            "assertNotEquals",
            "assertTrue",
            "assertFalse",
            "assertNull",
            "assertSame",
            "assertNotSame",
            "assertArrayEquals",
            "assertIterableEquals",
            "assertLinesMatch",
            "assertAll",
            "assertContentEquals",
            "assertContains",
            "assertIsNot"
        )
    private val VALUE_ASSERTIONS =
        setOf("assertThrows", "assertThrowsExactly", "assertFailsWith", "assertFails", "assertIs", "assertInstanceOf")
    private val STATEMENTS = setOf("val", "var", "for", "while", "do")
    private val ASSIGNMENTS = setOf("=", "+=", "-=", "*=", "/=", "%=")
    private val PARAMETERS = setOf(",", ":", "(", "->")

    /**
     * The kind of return type of the function at [function], from its declared type or its expression body, or null if
     * the function has no parameter list.
     */
    fun of(
        file: SourceFile,
        function: Int
    ): Kind? {
        val tokens = file.tokens
        val close =
            tokens.firstAfter(function) { tokens.isSymbol(it, "(") }?.let { tokens.pair(it) }?.last ?: return null
        val typed = tokens.isSymbol(close + 1, ":")
        val end =
            if (typed) {
                tokens.firstAfter(close) { tokens.isSymbol(it, "=") || tokens.isSymbol(it, "{") } ?: tokens.size
            } else {
                close + 1
            }
        val type = Expressions.simpleType(tokens.render((close + 2) until end).replace(" ", ""))
        return when {
            typed -> if (type == "Unit") Kind.UNIT else Kind.VALUE
            tokens.isSymbol(end, "=") -> expression(file, end + 1, tokens.statementEnd(end + 1))
            else -> Kind.UNIT
        }
    }

    private fun expression(
        file: SourceFile,
        start: Int,
        end: Int
    ): Kind {
        val tokens = file.tokens
        val single = start == end
        val chain = Chain.at(tokens, start)?.takeIf { it.end == end }
        val call = file.calls.lastOrNull { it.chain.start == start && it.chain.end == chain?.end }
        return when {
            single && tokens.isWord(start, "Unit") -> Kind.UNIT
            (start..end) in tokens.literals || (single && tokens[start].kind == Token.Kind.NUMBER) -> Kind.VALUE
            call == null || call.position != call.chain.links.lastIndex -> Kind.UNKNOWN
            Assertj.entries(file).any { it.chain.start == start } -> Kind.VALUE
            else -> call(file, call)
        }
    }

    private fun call(
        file: SourceFile,
        call: Call
    ): Kind {
        val tokens = file.tokens
        val name = call.simpleName
        val single = call.position == 0
        val type = call.link.typeArguments?.let { Expressions.simpleType(tokens.render(it).replace(" ", "")) }
        val lambda = call.link.lambda
        return when {
            single && name == "runTest" -> Kind.UNIT
            single && name == "runBlocking" && type != null -> if (type == "Unit") Kind.UNIT else Kind.VALUE
            single && name == "runCatching" -> Kind.VALUE
            name in SCOPES && lambda != null -> last(file, tokens.inside(lambda))
            else -> assertion(call)
        }
    }

    private fun assertion(call: Call): Kind {
        val name = call.simpleName
        val owner = call.name.substringBeforeLast('.', "")
        return when (name) {
            in UNIT_ASSERTIONS -> Kind.UNIT
            in VALUE_ASSERTIONS -> Kind.VALUE
            "assertNotNull" if owner == "kotlin.test" -> Kind.VALUE
            "assertNotNull" if owner.endsWith(".Assertions") -> Kind.UNIT
            else -> Kind.UNKNOWN
        }
    }

    private fun last(
        file: SourceFile,
        body: IntRange
    ): Kind {
        val tokens = file.tokens
        val parameters =
            tokens
                .forward(body.first)
                .takeWhile { tokens[it].kind == Token.Kind.WORD || tokens[it].text in PARAMETERS }
                .firstOrNull { tokens.isSymbol(it, "->") }
        val starts =
            generateSequence(parameters?.plus(1) ?: body.first) { start ->
                val next = tokens.statementEnd(start, body.last) + 1
                (if (tokens.isSymbol(next, ";")) next + 1 else next).takeIf { it <= body.last }
            }
        val start = starts.takeWhile { it <= body.last }.lastOrNull() ?: return Kind.UNIT
        val end = tokens.statementEnd(start, body.last)
        val assigned =
            tokens.forward(start).takeWhile { it <= end }.any {
                tokens[it].kind == Token.Kind.SYMBOL && tokens[it].text in ASSIGNMENTS
            }
        return if (tokens.word(start) in STATEMENTS || assigned) Kind.UNIT else expression(file, start, end)
    }
}

/**
 * `neverfail-test`: a disabled test without a reason, as a suppression comment requires. A
 * test that always skips itself without such a reason also counts, such as `assumeTrue(false)`, `Assumptions.abort()`,
 * or `throw TestAbortedException()`.
 */
class Junit5DisabledWithoutReason : SkipDetector {
    override val rule = "neverfail-test"
    override val profile = PROFILE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<DetectorIssue> {
        val tokens = file.tokens
        val disabled =
            annotations(file)
                .filter { !reasoned(tokens, it) }
                .map { DetectorIssue(tokens.line(it.at), MESSAGE) }
        val skips =
            calls(file)
                .filter { !reasoned(tokens, it) && always(tokens, it) }
                .map { DetectorIssue(it.line, SKIP) }
        return (disabled + skips).distinct().sortedBy { it.line }
    }

    override fun reasoned(file: SourceFile): List<Int> {
        val tokens = file.tokens
        return annotations(file).filter { reasoned(tokens, it) }.map { tokens[it.at].start } +
            calls(file).filter { reasoned(tokens, it) }.map { it.offset }
    }

    private fun annotations(file: SourceFile): List<Annotation> =
        Kotlin.annotations(file).filter { it.of(setOf("Disabled", "Ignore"), *JUNIT) }

    private fun calls(file: SourceFile): List<Call> =
        file.calls.filter { call ->
            call.simpleName in SKIPS &&
                (call.name.startsWith("org.junit.") || call.name.startsWith("Assumptions.") || aborted(call))
        }

    private fun aborted(call: Call): Boolean = call.simpleName == ABORTED

    private fun reasoned(
        tokens: Tokens,
        annotation: Annotation
    ): Boolean = Reasons.given(annotation.arguments?.let { Kotlin.reason(tokens, it) })

    private fun reasoned(
        tokens: Tokens,
        call: Call
    ): Boolean {
        val reason = call.arguments.drop(if (call.simpleName == "abort" || aborted(call)) 0 else 1)
        return Reasons.given(reason.joinToString(" ") { range -> stringsOf(tokens, range) })
    }

    private fun always(
        tokens: Tokens,
        call: Call
    ): Boolean {
        val constant =
            call.arguments
                .firstOrNull()
                ?.takeIf { it.size == 1 }
                ?.let { tokens[it.first].text }
        return when (call.simpleName) {
            "assumeTrue" -> constant == "false"
            "assumeFalse" -> constant == "true"
            ABORTED -> tokens.isWord(call.chain.start - 1, "throw")
            else -> true
        }
    }

    private fun stringsOf(
        tokens: Tokens,
        range: IntRange
    ): String = tokens.literals.among(range).joinToString(" ") { tokens.literals.text(it) }

    private companion object {
        const val ABORTED = "TestAbortedException"
        private val SKIPS = setOf("assumeTrue", "assumeFalse", "abort", ABORTED)
        const val MESSAGE =
            "A disabled test without a reason. Name the reason and the issue of the issue tracker in " +
                "@Disabled(\"...\"), or delete the test."
        const val SKIP = "The test always skips itself without a reason. Fix it, or disable it with a reason."
    }
}

/** `neverfail-test`: a catch that also swallows the AssertionError of a failed assertion. */
class Junit5CatchesAssertionError : Detector {
    override val rule = "neverfail-test"
    override val profile = PROFILE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<DetectorIssue> {
        val tokens = file.tokens
        return tokens.indices
            .filter { tokens.isWord(it, "catch") && tokens.isSymbol(it + 1, "(") }
            .filter { catch ->
                val inside = tokens.inside(catch + 1)
                val type = inside.firstOrNull { tokens.isSymbol(it, ":") }?.let { (it + 1)..inside.last }
                type != null &&
                    Expressions
                        .simpleType(file.imports.resolve(tokens.render(type).replace(" ", "")))
                        .let { it in CAUGHT || it.substringAfterLast('.') == "AssertionFailedError" }
            }.map { DetectorIssue(tokens.line(it), MESSAGE) }
    }

    private companion object {
        private val CAUGHT = setOf("Throwable", "AssertionError", "Error", "AssertionFailedError")
        const val MESSAGE =
            "The catch also swallows the AssertionError of a failed assertion. " +
                "Catch the exception that the code throws."
    }
}

/**
 * `neverfail-test`: an expected exception so broad that the test passes for the wrong failure. `assertFails`
 * counts, and so does `runCatching { }.isFailure` in `assertTrue`, which holds for any throwable.
 */
class Junit5BroadException :
    CallDetector(
        "neverfail-test",
        PROFILE,
        "The expected exception is so broad that the test passes for the wrong failure. Expect the exact type."
    ) {
    override fun matches(
        file: SourceFile,
        call: Call
    ): Boolean {
        val tokens = file.tokens
        val argument = call.arguments.firstOrNull()
        val condition = argument?.let { Kotlin.value(tokens, it) }
        val chain = condition?.let { Chain.at(tokens, it.first) }
        val outcome = if (call.simpleName == "assertTrue") "isFailure" else "isSuccess"
        val caught =
            call.simpleName in setOf("assertTrue", "assertFalse") && chain?.name == "runCatching.$outcome" &&
                chain.links.first().called && chain.end == condition.last
        if (call.simpleName !in setOf("assertThrows", "assertFailsWith")) {
            return call.simpleName == "assertFails" || caught
        }
        val type = call.link.typeArguments ?: argument?.let { Expressions.classLiteral(tokens, it) }
        return type != null && Expressions.broad(tokens, type)
    }
}

/** `neverfail-test`: an assertion that cannot fail. */
class Junit5TrivialAssertion :
    CallDetector(
        "neverfail-test",
        PROFILE,
        "The assertion cannot fail. Compare the result of the system under test with an independent value."
    ) {
    override fun matches(
        file: SourceFile,
        call: Call
    ): Boolean {
        val tokens = file.tokens
        val arguments = call.arguments.map { Kotlin.value(tokens, it) }
        return when (call.simpleName) {
            "assertTrue", "assertFalse" -> {
                val condition = call.link.lambda?.let { tokens.inside(it) } ?: arguments.firstOrNull()
                condition != null && Expressions.trivial(tokens, condition)
            }

            "assertEquals", "assertSame" -> {
                arguments.size >= 2 && Expressions.pair(tokens, arguments[0], arguments[1])
            }

            "assertNotNull" -> {
                arguments.firstOrNull()?.let { tokens.neverNull(it) } == true
            }

            "assertNull" -> {
                arguments.firstOrNull()?.let { it.size == 1 && tokens.isWord(it.first, "null") } == true
            }

            else -> {
                false
            }
        }
    }
}

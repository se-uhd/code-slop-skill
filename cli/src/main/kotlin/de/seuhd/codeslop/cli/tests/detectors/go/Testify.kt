package de.seuhd.codeslop.cli.tests.detectors.go

import de.seuhd.codeslop.cli.lang.Call
import de.seuhd.codeslop.cli.lang.Expressions
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Tokens
import de.seuhd.codeslop.cli.lang.firstAfter
import de.seuhd.codeslop.cli.lang.inside
import de.seuhd.codeslop.cli.lang.word
import de.seuhd.codeslop.cli.tests.CallDetector
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.Finding
import de.seuhd.codeslop.cli.tests.PatternDetector
import de.seuhd.codeslop.cli.tests.ScanContext
import de.seuhd.codeslop.cli.tests.Severity
import de.seuhd.codeslop.cli.tests.detectors.kotlin.plainCount

private const val PROFILE = "go/testify"

internal object Testify {
    private val PACKAGES = setOf("github.com/stretchr/testify/assert", "github.com/stretchr/testify/require")
    private const val SUITE = "github.com/stretchr/testify/suite"
    private val NAMES = setOf("assert", "require")
    private val OBJECTS = setOf("Assert", "Require")

    /**
     * The arguments of the testify assertion [call] after its `t`, or null when the call is none. An assertion is a
     * function of the packages, a method of the object of `assert.New(t)`, or a method of a suite or its `Require()`.
     */
    fun arguments(
        file: SourceFile,
        call: Call,
        objects: Objects = Objects.of(file)
    ): List<IntRange>? {
        val links = call.chain.links
        val root = links.first().name
        val suite = objects.suites.any { (name, body) -> name == root && call.link.index in body }
        return when {
            call.position == 1 && packaged(file, root) -> call.arguments.drop(1)
            call.position == 1 && (root in objects.held || suite) -> call.arguments
            call.position == 2 && suite && owner(call) -> call.arguments
            else -> null
        }
    }

    private fun packaged(
        file: SourceFile,
        root: String
    ): Boolean = file.imports.resolve(root) in PACKAGES || (!file.imports.binds(root) && root in NAMES)

    private fun owner(call: Call): Boolean {
        val owner = call.chain.links[1]
        return owner.name in OBJECTS && owner.calls.size == 1 && call.chain.arguments(owner).isEmpty()
    }

    fun assertion(
        file: SourceFile,
        call: Call
    ): Boolean = arguments(file, call) != null

    fun compared(arguments: List<IntRange>): Pair<IntRange, IntRange>? =
        arguments.takeIf { it.size >= 2 }?.let { it[0] to it[1] }

    fun errorText(
        tokens: Tokens,
        range: IntRange
    ): Boolean = tokens.render(range).endsWith(" . Error ( )")

    class Objects(
        val held: Set<String>,
        val suites: List<Pair<String, IntRange>>
    ) {
        companion object {
            fun of(file: SourceFile): Objects {
                val tokens = file.tokens
                val held =
                    file.calls
                        .filter { it.position == 1 && it.simpleName == "New" && it.rest.isEmpty() }
                        .filter {
                            file.imports.resolve(
                                it.chain.links
                                    .first()
                                    .name
                            ) in PACKAGES ||
                                it.chain.links
                                    .first()
                                    .name in NAMES
                        }.filter {
                            tokens.isSymbol(
                                it.chain.start - 1,
                                ":="
                            ) || tokens.isSymbol(it.chain.start - 1, "=")
                        }.mapNotNull { tokens.word(it.chain.start - 2) }
                        .toSet()
                val types = suiteTypes(file)
                val suites =
                    tokens.indices
                        .filter { tokens.isWord(it, "func") && tokens.isSymbol(it + 1, "(") }
                        .mapNotNull { start -> method(tokens, start, types) }
                return Objects(held, suites)
            }

            private fun suiteTypes(file: SourceFile): Set<String> {
                val tokens = file.tokens
                return tokens.indices
                    .filter { tokens.isWord(it, "type") && tokens.isWord(it + 2, "struct") }
                    .filter { type ->
                        val struct = type + 2
                        val body = if (tokens.isSymbol(struct + 1, "{")) tokens.inside(struct + 1) else IntRange.EMPTY
                        body.any { index ->
                            tokens.isSymbol(index, ".") && tokens.isWord(index + 1, "Suite") &&
                                file.imports.resolve(tokens[index - 1].text) == SUITE
                        }
                    }.mapNotNull { tokens.word(it + 1) }
                    .toSet()
            }

            private fun method(
                tokens: Tokens,
                start: Int,
                types: Set<String>
            ): Pair<String, IntRange>? {
                val receiver = tokens.inside(start + 1)
                val name = receiver.firstOrNull()?.let { tokens.word(it) } ?: return null
                val type = receiver.lastOrNull()?.let { tokens.word(it) }
                val open =
                    tokens.firstAfter(
                        tokens.partner(start + 1)
                    ) { tokens.isSymbol(it, "{") || tokens.isWord(it, "func") }
                return if (type in types && open != null && tokens.isSymbol(open, "{")) {
                    name to (open..tokens.partner(open))
                } else {
                    null
                }
            }
        }
    }
}

/** N9: any error passes. */
class TestifyAnyError :
    PatternDetector(
        "N9",
        PROFILE,
        """\b(?:require|assert)\.Error\(\s*t\s*,\s*\w+\s*\)""",
        "The test passes for any error. Check it with errors.Is or errors.As.",
        Severity.CANDIDATE
    )

/**
 * A detector of the testify assertions of a file, which [matches] gets with their arguments after `t`. The assertion
 * objects of `assert.New(t)` and the suites of the file are found once per file.
 */
abstract class TestifyAssertionDetector(
    final override val rule: String,
    private val message: String
) : Detector {
    final override val profile = PROFILE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> {
        val objects = Testify.Objects.of(file)
        return file.calls
            .filter { call -> Testify.arguments(file, call, objects)?.let { matches(file, call, it) } == true }
            .map { Finding(it.line, message) }
            .distinct()
    }

    protected abstract fun matches(
        file: SourceFile,
        call: Call,
        arguments: List<IntRange>
    ): Boolean
}

/** I1c: a sentinel error compared by its text, in `EqualError`, `ErrorContains`, `Equal`, or `Contains`. */
class TestifySentinelText :
    TestifyAssertionDetector("I1c", "The test compares a sentinel error by its text. Use require.ErrorIs.") {
    override fun matches(
        file: SourceFile,
        call: Call,
        arguments: List<IntRange>
    ): Boolean {
        val texts = arguments.map { Testify.errorText(file.tokens, it) }
        return when (call.simpleName) {
            "EqualError", "ErrorContains" -> texts.getOrNull(1) == true
            "Equal", "EqualValues", "Contains" -> texts.size >= 2 && texts[0] && texts[1]
            else -> false
        }
    }
}

/**
 * I2: call counts of a testify mock, with `AssertNumberOfCalls` or `.On(...).Times(n)`. A count of 0 checks that
 * nothing happened, and 1 is the plain `Once`, so neither is a finding.
 */
class TestifyCallCounts :
    CallDetector("I2", PROFILE, "Call counts break on a refactoring that keeps the behavior. Assert the outcome.") {
    override fun matches(
        file: SourceFile,
        call: Call
    ): Boolean {
        val mocked =
            call.chain.links
                .take(call.position)
                .any { it.name == "On" }
        val count =
            when (call.simpleName) {
                "AssertNumberOfCalls" -> call.arguments.getOrNull(COUNT)
                "Times" -> call.arguments.singleOrNull().takeIf { mocked }
                else -> null
            }
        return count != null && !plainCount(file.tokens, count)
    }

    private companion object {
        const val COUNT = 2
    }
}

/**
 * T3: a testify assertion that cannot fail: a value compared with itself, two literals, a constant condition, or a
 * literal checked for nil.
 */
class TestifyTrivialAssertion :
    TestifyAssertionDetector(
        "T3",
        "The assertion cannot fail. Compare the result of the code under test with an independent value."
    ) {
    override fun matches(
        file: SourceFile,
        call: Call,
        arguments: List<IntRange>
    ): Boolean {
        val tokens = file.tokens
        val first = arguments.firstOrNull()
        val literal = first != null && Expressions.literal(tokens, first)
        return when (call.simpleName) {
            in COMPARISONS -> Testify.compared(arguments)?.let { (a, b) -> Expressions.pair(tokens, a, b) } == true
            "True", "False" -> first != null && trivial(file, first)
            "Nil" -> literal && tokens.isWord(first.first, "nil")
            "NotNil" -> literal && !tokens.isWord(first.first, "nil")
            else -> false
        }
    }

    private fun trivial(
        file: SourceFile,
        condition: IntRange
    ): Boolean {
        val tokens = file.tokens
        val call = file.calls.firstOrNull { it.chain.start == condition.first && it.chain.end == condition.last }
        val arguments = call?.arguments.orEmpty()
        val same = arguments.size == 2 && Expressions.same(tokens, arguments.first(), arguments.last())
        return Expressions.trivial(tokens, condition) || (call?.name in setOf("errors.Is", "reflect.DeepEqual") && same)
    }

    private companion object {
        private val COMPARISONS =
            setOf(
                "Equal",
                "EqualValues",
                "Exactly",
                "Same",
                "ElementsMatch",
                "GreaterOrEqual",
                "LessOrEqual",
                "Subset",
                "InDelta"
            )
    }
}

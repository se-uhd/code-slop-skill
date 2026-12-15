package de.seuhd.codeslop.cli.tests.detectors.kotlin

import de.seuhd.codeslop.cli.lang.Call
import de.seuhd.codeslop.cli.lang.Chain
import de.seuhd.codeslop.cli.lang.Expressions
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Tokens
import de.seuhd.codeslop.cli.lang.enclosing
import de.seuhd.codeslop.cli.lang.inside
import de.seuhd.codeslop.cli.lang.word
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.Finding
import de.seuhd.codeslop.cli.tests.PatternDetector
import de.seuhd.codeslop.cli.tests.ScanContext
import de.seuhd.codeslop.cli.tests.Severity

private const val PROFILE = "kotlin/assertj"

internal object Assertj {
    private val CONFIGURATION =
        setOf(
            "as",
            "describedAs",
            "withFailMessage",
            "overridingErrorMessage",
            "withRepresentation",
            "withThreadDumpOnError",
            "usingComparator",
            "usingDefaultComparator",
            "usingRecursiveComparison",
            "usingElementComparator",
            "usingRecursiveFieldByFieldElementComparator",
            "usingFieldByFieldElementComparator",
            "usingComparatorForType",
            "usingComparatorForFields",
            "usingOverriddenEquals",
            "ignoringFields",
            "ignoringFieldsMatchingRegexes",
            "ignoringFieldsOfTypes",
            "ignoringCollectionOrder",
            "ignoringActualNullFields",
            "ignoringExpectedNullFields",
            "ignoringAllOverriddenEquals",
            "withStrictTypeChecking",
            "withComparatorForFields",
            "withEqualsForFields",
            "extracting",
            "flatExtracting",
            "asList",
            "asString",
            "filteredOn",
            "map",
            "flatMap",
            "inHexadecimal",
            "inBinary",
            "inUnicode"
        )

    private val SCOPES = setOf("also", "let", "run", "apply")
    private val NO_CHECKS = setOf("takeIf", "takeUnless", "toString", "hashCode")
    private val BDD = setOf("org.assertj.core.api.BDDAssertions.then", "BDDAssertions.then")
    private val KEEPS_SUBJECT =
        Regex("^(?:is|has|contains|does|starts|ends|matches|satisfies)[A-Z]\\w*|^(?:as|describedAs)$")
    private const val PACKAGE = "org.assertj."
    private val IMPORT = Regex("""(?m)^\s*import\s+org\.assertj\.""")
    private val STAR_IMPORT = Regex("""(?m)^\s*import\s+org\.assertj\.[\w.]*\*""")
    private val ENTRIES =
        setOf(
            "assertThat",
            "assertThatCode",
            "assertThatThrownBy",
            "assertThatExceptionOfType",
            "assertThatException",
            "assertThatRuntimeException",
            "assertThatNullPointerException",
            "assertThatIllegalArgumentException",
            "assertThatIllegalStateException",
            "assertThatIOException",
            "assertThatIndexOutOfBoundsException",
            "assertThatReflectiveOperationException",
            "assertThatNoException",
            "assertThatObject",
            "assertThatCollection",
            "assertThatIterable",
            "assertThatIterator",
            "assertThatList",
            "assertThatStream",
            "assertThatPath",
            "assertThatPredicate",
            "assertThatComparable"
        )

    /**
     * The calls that the imports resolve to AssertJ, such as `assertThat(x)` and `then(x)`. An unimported name counts
     * after a star import of AssertJ, and a member call such as `softly.assertThat(x)` after any AssertJ import. A test
     * helper and the Hamcrest `assertThat(actual, matcher)` are not entries.
     */
    fun entries(file: SourceFile): List<Call> {
        val imported = IMPORT.containsMatchIn(file.code)
        val star = STAR_IMPORT.containsMatchIn(file.code)
        return file.calls.filter { it.link.called && entry(file, it, imported, star) }
    }

    private fun entry(
        file: SourceFile,
        call: Call,
        imported: Boolean,
        star: Boolean
    ): Boolean {
        val simple = call.simpleName
        val root =
            call.chain.links
                .first()
                .name
        val named = simple in ENTRIES && call.arguments.size <= 1 && !file.imports.binds(root)
        return when {
            call.name in BDD -> true
            call.name.startsWith(PACKAGE) -> call.name.substringAfterLast('.').startsWith("assertThat")
            call.position == 0 -> named && star
            else -> named && imported && call.position == 1
        }
    }

    /** Whether [entry] is `assertThat` or the BDD `then`, which take the value that the checks compare. */
    fun comparesValue(entry: Call): Boolean = entry.name.substringAfterLast('.') == "assertThat" || entry.name in BDD

    fun check(entry: Call): Chain.Link? = checks(entry).firstOrNull()

    /**
     * The links after [entry] that may check the value, without configuration calls such as `as` and without Kotlin
     * calls that check nothing, such as `toString` or `also { println(it) }`. A scope function counts if its lambda
     * calls a check.
     */
    fun checks(entry: Call): List<Chain.Link> =
        entry.rest.filter { link ->
            val called = link.called || PROPERTY.matches(link.name)
            val scope = link.name in SCOPES
            called && link.name !in CONFIGURATION && link.name !in NO_CHECKS && (!scope || checksIn(entry.chain, link))
        }

    private fun checksIn(
        chain: Chain,
        link: Chain.Link
    ): Boolean {
        val tokens = chain.tokens
        val body = (link.lambda ?: link.calls.lastOrNull())?.let { tokens.inside(it) } ?: return false
        val receiver = link.name == "run" || link.name == "apply"
        return body.any { index ->
            val word = tokens.word(index) != null && tokens.isSymbol(index + 1, "(")
            val member = tokens.isSymbol(index - 1, ".")
            word && if (receiver) !member else member && tokens.isWord(index - 2, "it")
        }
    }

    /** The `isEqualTo` and `isSameAs` links of [entry] before which every link keeps the value as the subject. */
    fun comparisons(entry: Call): List<Chain.Link> =
        entry.rest
            .takeWhile { KEEPS_SUBJECT.matches(it.name) || (it.name in CONFIGURATION && it.name.startsWith("using")) }
            .filter { it.name in setOf("isEqualTo", "isSameAs") }

    private val PROPERTY = Regex("^(?:is|has|does)[A-Z]\\w*")
}

/**
 * `assertion-without-check`: an assertion builder without a terminal call checks nothing, also when a Kotlin function
 * such as `also` passes it on unchecked. An assertion that the test returns, passes as an argument, or stores in a
 * variable that it uses later is not a finding.
 */
class AssertjAssertionWithoutCheck : Detector {
    override val rule = "assertion-without-check"
    override val profile = PROFILE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> =
        Assertj
            .entries(file)
            .filter { Assertj.check(it) == null && !(it.position == 0 && Kotlin.returned(file.tokens, it.chain.start)) }
            .filter { !(it.position == 0 && passedOn(file, it)) }
            .map { Finding(it.line, "The assertion has no check, such as isEqualTo, so it passes.") }

    private fun passedOn(
        file: SourceFile,
        entry: Call
    ): Boolean {
        val tokens = file.tokens
        val start = entry.chain.start
        val argument = tokens.enclosing(start)?.let { tokens.isSymbol(it, "(") && tokens.word(it - 1) != null } == true
        val variable =
            tokens.word(start - 2)?.takeIf { tokens.isSymbol(start - 1, "=") && tokens.isWord(start - 3, "val", "var") }
        val used = variable != null && (entry.chain.end + 1 until tokens.size).any { tokens.isWord(it, variable) }
        return argument || used
    }
}

/**
 * `always-passing-test`: an assertion that compares a value with itself in a comparison that still checks that value,
 * or that compares a constant with constants, such as `assertThat(1 + 1).isEqualTo(2)`.
 */
class AssertjTrivialAssertion : Detector {
    override val rule = "always-passing-test"
    override val profile = PROFILE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> {
        val tokens = file.tokens
        return Assertj
            .entries(file)
            .filter { Assertj.comparesValue(it) }
            .filter { entry ->
                val actual = entry.arguments.singleOrNull() ?: return@filter false
                val check = Assertj.check(entry) ?: return@filter false
                val expected = arguments(tokens, check)
                val compared =
                    Assertj.comparisons(entry).any { comparison ->
                        arguments(tokens, comparison).singleOrNull()?.let { Expressions.pair(tokens, actual, it) } ==
                            true
                    }
                compared || (Expressions.constant(tokens, actual) && expected.all { Expressions.constant(tokens, it) })
            }.map {
                Finding(
                    it.line,
                    "The assertion cannot fail. Compare the result of the code under test with an independent value."
                )
            }
    }

    private fun arguments(
        tokens: Tokens,
        link: Chain.Link
    ): List<IntRange> =
        link.calls
            .firstOrNull()
            ?.let { tokens.arguments(it) }
            .orEmpty()
}

/**
 * `broad-expected-failure`: an expected exception so broad that the test passes for the wrong failure. The detector
 * reports a broad type in `isInstanceOf`, `isInstanceOfAny`, or `assertThatExceptionOfType`, a call of
 * `assertThatException()`, and a result of `catchThrowable` that the test only checks for null.
 */
class AssertjBroadException : Detector {
    override val rule = "broad-expected-failure"
    override val profile = PROFILE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> {
        val tokens = file.tokens
        return Assertj
            .entries(file)
            .filter { entry ->
                val checks = Assertj.checks(entry)
                val types =
                    checks
                        .filter { it.name in setOf("isInstanceOf", "isExactlyInstanceOf", "isInstanceOfAny") }
                        .flatMap { link ->
                            val arguments =
                                link.calls
                                    .firstOrNull()
                                    ?.let { open -> tokens.arguments(open) }
                                    .orEmpty()
                            if (link.name == "isInstanceOfAny") arguments else arguments.take(1)
                        } +
                        listOfNotNull(
                            entry.arguments.firstOrNull().takeIf {
                                entry.simpleName ==
                                    "assertThatExceptionOfType"
                            }
                        )
                val caught = entry.arguments.singleOrNull()?.let { tokens.word(it.first) } in CATCHES
                val nonNull = checks.isNotEmpty() && checks.all { it.name == "isNotNull" }
                entry.simpleName in ANY || (caught && nonNull) ||
                    types.any { argument ->
                        Expressions.classLiteral(tokens, argument)?.let { Expressions.broad(tokens, it) } == true
                    }
            }.map { Finding(it.line, MESSAGE) }
    }

    private companion object {
        private val ANY = setOf("assertThatException", "assertThatRuntimeException")
        private val CATCHES = setOf("catchThrowable", "catchException", "catchRuntimeException")
        const val MESSAGE =
            "The expected exception is so broad that the test passes for the wrong failure. Expect the exact type."
    }
}

/** `weak-assertion-of-known-value`: a weak assertion where the exact value is known. */
class AssertjWeakAssertion :
    PatternDetector(
        "weak-assertion-of-known-value",
        PROFILE,
        """\.(?:isNotNull|isNotEmpty)\(\s*\)""",
        "A weak assertion. Assert the exact value if it is known.",
        Severity.CANDIDATE
    )

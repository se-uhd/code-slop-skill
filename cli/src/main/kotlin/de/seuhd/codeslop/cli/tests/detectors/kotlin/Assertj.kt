package de.seuhd.codeslop.cli.tests.detectors.kotlin

import de.seuhd.codeslop.cli.lang.Call
import de.seuhd.codeslop.cli.lang.Chain
import de.seuhd.codeslop.cli.lang.Expressions
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.Finding
import de.seuhd.codeslop.cli.tests.PatternDetector
import de.seuhd.codeslop.cli.tests.ScanContext
import de.seuhd.codeslop.cli.tests.Severity

private const val PROFILE = "kotlin/assertj"

/** The calls of AssertJ that start with `assertThat`, also under an alias of their import or after `softly.`. */
internal object Assertj {
    /** The methods that configure an assertion or move to another value, but check nothing. */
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

    fun entries(file: SourceFile): List<Call> =
        file.calls.filter { it.name.substringAfterLast('.').startsWith("assertThat") && it.link.called }

    /** The first link after [entry] that checks something, or null. */
    fun check(entry: Call): Chain.Link? = checks(entry).firstOrNull()

    /**
     * The links after [entry] that are checks: a call, or a check that Kotlin reads as a property, such as
     * `isNotNull`, and no method that configures the assertion.
     */
    fun checks(entry: Call): List<Chain.Link> =
        entry.rest.filter { (it.called || PROPERTY.matches(it.name)) && it.name !in CONFIGURATION }

    private val PROPERTY = Regex("^(?:is|has|does)[A-Z]\\w*")
}

/** N4: an assertion builder without a terminal call checks nothing. */
class AssertjAssertionWithoutCheck : Detector {
    override val rule = "N4"
    override val profile = PROFILE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> =
        Assertj
            .entries(file)
            .filter { Assertj.check(it) == null && !(it.position == 0 && Kotlin.returned(file.tokens, it.chain.start)) }
            .map { Finding(it.line, "The assertion has no check, such as isEqualTo, so it passes.") }
}

/** T3: an assertion that compares a value with itself or checks a literal. */
class AssertjTrivialAssertion : Detector {
    override val rule = "T3"
    override val profile = PROFILE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> {
        val tokens = file.tokens
        return Assertj
            .entries(file)
            .filter { it.name.substringAfterLast('.') == "assertThat" }
            .filter { entry ->
                val actual = entry.arguments.singleOrNull() ?: return@filter false
                val check = Assertj.check(entry) ?: return@filter false
                val expected =
                    check.calls
                        .firstOrNull()
                        ?.let { tokens.arguments(it) }
                        .orEmpty()
                val compared = check.name in setOf("isEqualTo", "isSameAs") && expected.size == 1
                (compared && Expressions.pair(tokens, actual, expected.single())) ||
                    (Expressions.literal(tokens, actual) && expected.all { Expressions.literal(tokens, it) })
            }.map {
                Finding(
                    it.line,
                    "The assertion cannot fail. Compare the result of the code under test with an independent value."
                )
            }
    }
}

/** N9: an expected exception so broad that the test passes for the wrong failure. */
class AssertjBroadException : Detector {
    override val rule = "N9"
    override val profile = PROFILE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> {
        val tokens = file.tokens
        return Assertj
            .entries(file)
            .filter { entry ->
                val types =
                    Assertj
                        .checks(
                            entry
                        ).filter { it.name in setOf("isInstanceOf", "isExactlyInstanceOf") }
                        .mapNotNull {
                            it.calls.firstOrNull()?.let { open -> tokens.arguments(open).firstOrNull() }
                        } +
                        listOfNotNull(
                            entry.arguments.firstOrNull().takeIf {
                                entry.simpleName ==
                                    "assertThatExceptionOfType"
                            }
                        )
                types.any { argument ->
                    Expressions.classLiteral(tokens, argument)?.let { Expressions.broad(tokens, it) } == true
                }
            }.map { Finding(it.line, MESSAGE) }
    }

    private companion object {
        const val MESSAGE =
            "The expected exception is so broad that the test passes for the wrong failure. Expect the exact type."
    }
}

/** N11: a weak assertion where the exact value is known. */
class AssertjWeakAssertion :
    PatternDetector(
        "N11",
        PROFILE,
        """\.(?:isNotNull|isNotEmpty|is[2345]xx\w*)\(\s*\)""",
        "A weak assertion. Assert the exact value if it is known.",
        Severity.CANDIDATE
    )

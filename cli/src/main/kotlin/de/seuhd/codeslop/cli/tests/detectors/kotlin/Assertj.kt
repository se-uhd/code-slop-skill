package de.seuhd.codeslop.cli.tests.detectors.kotlin

import de.seuhd.codeslop.cli.lang.Call
import de.seuhd.codeslop.cli.lang.Chain
import de.seuhd.codeslop.cli.lang.Expressions
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Tokens
import de.seuhd.codeslop.cli.lang.enclosing
import de.seuhd.codeslop.cli.lang.word
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.DetectorIssue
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

    /**
     * The links after [entry] that may check the value, without configuration calls such as `as` and without Kotlin
     * calls that check nothing, such as `toString`. A scope function such as `also` counts if its lambda uses the
     * assertion ([ScopeFunctions.uses]).
     */
    fun checks(
        entry: Call,
        scopes: ScopeFunctions
    ): List<Chain.Link> =
        entry.rest.filter { link ->
            val called = link.called || property(link.name)
            val used = link.name !in ScopeFunctions.NAMES || scopes.uses(link)
            called && used && link.name !in CONFIGURATION && link.name !in NO_CHECKS
        }

    /** Whether [name] is that of a check without parentheses, such as `isNotNull` in Kotlin. */
    fun property(name: String): Boolean = PROPERTY.matches(name)

    /** The `isEqualTo` and `isSameAs` links of [entry] before which every link keeps the value as the subject. */
    fun comparisons(entry: Call): List<Chain.Link> =
        entry.rest
            .takeWhile { KEEPS_SUBJECT.matches(it.name) || (it.name in CONFIGURATION && it.name.startsWith("using")) }
            .filter { it.name in setOf("isEqualTo", "isSameAs") }

    private val PROPERTY = Regex("^(?:is|has|does)[A-Z]\\w*")
}

/**
 * `neverfail-test`: an assertion builder without a terminal call checks nothing. An assertion that the lambda of a
 * scope function such as `also` uses other than in `println(it)` is not a finding, because the lambda can check it or
 * pass it on. Neither is one that the test returns, passes as an argument, or assigns, except to a `val` or `var`
 * without a declared type if the variable occurs in the rest of the file at most in `println(x)`.
 */
class AssertjAssertionWithoutCheck : Detector {
    override val rule = "neverfail-test"
    override val profile = PROFILE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<DetectorIssue> {
        val scopes = ScopeFunctions(file.tokens)
        return Assertj
            .entries(file)
            .filter { Assertj.checks(it, scopes).isEmpty() && !passedOn(file.tokens, it.chain, scopes) }
            .map { DetectorIssue(it.line, "The assertion has no check, such as isEqualTo, and always passes.") }
    }

    private fun passedOn(
        tokens: Tokens,
        chain: Chain,
        scopes: ScopeFunctions
    ): Boolean {
        val before = chain.start - 1
        val block = tokens.enclosing(chain.start)
        val called = block != null && (tokens.word(block - 1) != null || tokens.isSymbol(block - 1, ">"))
        val variable = tokens.word(before - 1)?.takeIf { tokens.isWord(before - 2, "val", "var") }
        val assigned =
            tokens.isSymbol(before, "=") && (variable == null || scopes.names(variable, chain.end, tokens.size))
        val returned =
            tokens.isWord(if (tokens.isSymbol(before - 1, "@")) before - 2 else before, "return") &&
                tokens.line(before) == tokens.line(chain.start)
        return returned || assigned || tokens.isSymbol(before, "+=") || (called && tokens.isSymbol(block, "("))
    }
}

/**
 * `neverfail-test`: an assertion that compares a value with itself in a comparison that still checks that value,
 * or that compares a constant only with constants, such as `assertThat(1 + 1).isEqualTo(2)`. A constant is not an
 * finding when a lambda of the chain can use the assertion, because the detector does not read the checks in it.
 */
class AssertjTrivialAssertion : Detector {
    override val rule = "neverfail-test"
    override val profile = PROFILE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<DetectorIssue> {
        val tokens = file.tokens
        val scopes = ScopeFunctions(tokens)
        return Assertj
            .entries(file)
            .filter { Assertj.comparesValue(it) }
            .filter { entry ->
                val actual = entry.arguments.singleOrNull() ?: return@filter false
                val checks = Assertj.checks(entry, scopes)
                val read = checks.isNotEmpty() && checks.none { it.name in ScopeFunctions.NAMES || it.lambda != null }
                val values = checks.flatMap { arguments(tokens, it) } + listOf(actual)
                val compared =
                    Assertj.comparisons(entry).any { comparison ->
                        arguments(tokens, comparison).singleOrNull()?.let { Expressions.pair(tokens, actual, it) } ==
                            true
                    }
                compared || (read && values.all { Expressions.constant(tokens, it) })
            }.map {
                DetectorIssue(
                    it.line,
                    "The assertion cannot fail. Compare the result of the system under test with an independent value."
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
 * `neverfail-test`: an expected exception so broad that the test passes for the wrong failure. The detector
 * reports a broad type in `isInstanceOf`, `isInstanceOfAny`, or `assertThatExceptionOfType`, a call of
 * `assertThatException()`, and a result of `catchThrowable` that the test only checks for null. The lambda of a scope
 * function such as `also` that uses the assertion counts as another check, and the detector does not read a type in it.
 */
class AssertjBroadException : Detector {
    override val profile = PROFILE
    override val rule = "neverfail-test"

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<DetectorIssue> {
        val tokens = file.tokens
        val scopes = ScopeFunctions(tokens)
        return Assertj
            .entries(file)
            .filter { entry ->
                val checks = Assertj.checks(entry, scopes)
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
            }.map { DetectorIssue(it.line, MESSAGE) }
    }

    private companion object {
        private val ANY = setOf("assertThatException", "assertThatRuntimeException")
        private val CATCHES = setOf("catchThrowable", "catchException", "catchRuntimeException")
        const val MESSAGE =
            "The expected exception is so broad that the test passes for the wrong failure. Expect the exact type."
    }
}

/**
 * `neverfail-test`: a weak assertion where the exact value is known. A check before another link of its chain gives no
 * finding. In `isNotEmpty().allSatisfy { ... }`, for example, the second check passes for an empty collection. Kotlin
 * has `isNotEmpty()` too, so it counts only after a function such as `assertThat(x)` or after `then(x)` of
 * `BDDAssertions`.
 */
class AssertjWeakAssertion : Detector {
    override val rule = "neverfail-test"
    override val profile = PROFILE
    override val severity = Severity.WARNING

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<DetectorIssue> {
        val tokens = file.tokens
        val chained =
            file.calls
                .filter { it.simpleName == "isNotEmpty" && ASSERTION.containsMatchIn(it.name) }
                .filter { call -> call.chain.links.none { it.name in ENTRIES && call.chain.arguments(it).isEmpty() } }
                .mapTo(HashSet()) { it.link.index }
        return tokens.indices
            .filter { it in chained || (tokens.isWord(it, "isNotNull") && !Chain.starts(tokens, it)) }
            .mapNotNull { Chain.at(tokens, it) }
            .filter { weak(it) }
            .map { DetectorIssue(tokens.line(it.start), "A weak assertion. Assert the exact value if it is known.") }
    }

    private fun weak(chain: Chain): Boolean {
        val link = chain.links.singleOrNull() ?: return false
        val declared = link.lambda != null || chain.tokens.getOrNull(chain.end + 1)?.text in setOf("=", ":")
        return !declared && link.calls.isNotEmpty() && chain.arguments(link).isEmpty()
    }

    private companion object {
        private val ENTRIES = setOf("assertThat", "then")
        private val ASSERTION = Regex("""(?:^|\.)assertThat\w*\.|(?:^|BDDAssertions\.)then\.""")
    }
}

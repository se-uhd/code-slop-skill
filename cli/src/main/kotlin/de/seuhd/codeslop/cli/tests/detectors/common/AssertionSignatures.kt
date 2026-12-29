package de.seuhd.codeslop.cli.tests.detectors.common

import de.seuhd.codeslop.cli.lang.Call

/**
 * The parameters of an assertion before its message, as its framework documents them. Each is a `value` that the
 * assertion compares, `code` that it runs, a `type`, or an `other` argument, such as a tolerance. [block] gives the
 * parameters of the Kotlin form that takes the condition in a trailing lambda and the message before the lambda.
 * Without [block], a trailing lambda holds code that the assertion runs, or its message, and the assertion does not
 * compare it. With [every], each argument is a value, as in the assertions of bats-assert, which do not take a message.
 */
class AssertionSignature(
    parameters: String,
    block: String? = null,
    private val every: Boolean = false
) {
    private val values = positions(parameters)

    /** The number of the parameters before the message. */
    val size: Int = parameters.split(' ').count { it.isNotEmpty() }
    private val block = block?.let(::positions)

    /** The arguments among [arguments] that the assertion compares, and its trailing [lambda] when it checks it. */
    fun values(
        arguments: List<IntRange>,
        lambda: IntRange?
    ): List<IntRange> =
        when {
            every -> arguments
            lambda != null && block != null -> block.mapNotNull(arguments::getOrNull) + listOf(lambda)
            else -> values.mapNotNull(arguments::getOrNull)
        }

    private fun positions(parameters: String): List<Int> =
        parameters
            .split(' ')
            .withIndex()
            .filter { it.value == VALUE }
            .map { it.index }

    private companion object {
        const val VALUE = "value"
    }
}

internal object AssertionSignatures {
    private val TESTIFY =
        signatures(
            "Condition" to "code",
            "Contains" to "value value",
            "DirExists" to "value",
            "ElementsMatch" to "value value",
            "Empty" to "value",
            "Equal" to "value value",
            "EqualError" to "value value",
            "EqualExportedValues" to "value value",
            "EqualValues" to "value value",
            "Error" to "value",
            "ErrorAs" to "value value",
            "ErrorContains" to "value value",
            "ErrorIs" to "value value",
            "Eventually" to "code other other",
            "EventuallyWithT" to "code other other",
            "Exactly" to "value value",
            "Fail" to "",
            "FailNow" to "",
            "False" to "value",
            "FileExists" to "value",
            "Greater" to "value value",
            "GreaterOrEqual" to "value value",
            "HTTPBodyContains" to "code other other other value",
            "HTTPError" to "code other other other",
            "HTTPRedirect" to "code other other other",
            "HTTPStatusCode" to "code other other other value",
            "HTTPSuccess" to "code other other other",
            "Implements" to "type value",
            "InDelta" to "value value other",
            "InDeltaMapValues" to "value value other",
            "InDeltaSlice" to "value value other",
            "InEpsilon" to "value value other",
            "InEpsilonSlice" to "value value other",
            "IsDecreasing" to "value",
            "IsIncreasing" to "value",
            "IsNonDecreasing" to "value",
            "IsNonIncreasing" to "value",
            "IsType" to "type value",
            "JSONEq" to "value value",
            "Len" to "value value",
            "Less" to "value value",
            "LessOrEqual" to "value value",
            "Negative" to "value",
            "Never" to "code other other",
            "Nil" to "value",
            "Panics" to "code",
            "PanicsWithError" to "value code",
            "PanicsWithValue" to "value code",
            "Positive" to "value",
            "Regexp" to "value value",
            "Same" to "value value",
            "Subset" to "value value",
            "True" to "value",
            "WithinDuration" to "value value other",
            "WithinRange" to "value value value",
            "YAMLEq" to "value value",
            "Zero" to "value"
        ).let { bases -> bases + bases.mapKeys { [name, _] -> name + FORMAT } }

    private val KOTLIN =
        signatures(
            "assert" to "value",
            "assertAll" to "",
            "assertArrayEquals" to "value value",
            "assertContains" to "value value",
            "assertContentEquals" to "value value",
            "assertDoesNotThrow" to "code",
            "assertEquals" to "value value",
            "assertFails" to "code",
            "assertFailsWith" to "type code",
            "assertInstanceOf" to "type value",
            "assertIs" to "value",
            "assertIterableEquals" to "value value",
            "assertLinesMatch" to "value value",
            "assertNull" to "value",
            "assertSame" to "value value",
            "assertThrows" to "type code",
            "assertThrowsExactly" to "type code",
            "assertTimeout" to "other code",
            "assertTimeoutPreemptively" to "other code"
        ) + ("assertTrue" to AssertionSignature("value", block = ""))

    private val SWIFT =
        signatures(
            "assert" to "value",
            "XCTAssert" to "value",
            "XCTAssertEqual" to "value value",
            "XCTAssertGreaterThan" to "value value",
            "XCTAssertGreaterThanOrEqual" to "value value",
            "XCTAssertIdentical" to "value value",
            "XCTAssertLessThan" to "value value",
            "XCTAssertLessThanOrEqual" to "value value",
            "XCTAssertNil" to "value",
            "XCTAssertNoThrow" to "code",
            "XCTAssertThrowsError" to "code",
            "XCTAssertTrue" to "value"
        )

    private val TYPESCRIPT =
        signatures(
            "assert" to "value",
            "deepEqual" to "value value",
            "deepStrictEqual" to "value value",
            "equal" to "value value",
            "fail" to "",
            "ifError" to "value",
            "match" to "value value",
            "ok" to "value",
            "partialDeepStrictEqual" to "value value",
            "rejects" to "code value",
            "strictEqual" to "value value",
            "throws" to "code value"
        )

    private val PYTHON =
        signatures(
            "assertAlmostEqual" to "value value other",
            "assertCountEqual" to "value value",
            "assertDictEqual" to "value value",
            "assertEqual" to "value value",
            "assertEquals" to "value value",
            "assertGreater" to "value value",
            "assertGreaterEqual" to "value value",
            "assertIn" to "value value",
            "assertIs" to "value value",
            "assertIsInstance" to "value type",
            "assertIsNone" to "value",
            "assertIsNotNone" to "value",
            "assertLess" to "value value",
            "assertLessEqual" to "value value",
            "assertListEqual" to "value value",
            "assertLogs" to "other other",
            "assertMultiLineEqual" to "value value",
            "assertRaises" to "type code",
            "assertRaisesRegex" to "type value code",
            "assertRegex" to "value value",
            "assertSequenceEqual" to "value value",
            "assertSetEqual" to "value value",
            "assertTrue" to "value",
            "assertTupleEqual" to "value value",
            "assertWarns" to "type code",
            "assertWarnsRegex" to "type value code"
        )

    private val SHELL =
        listOf(
            "assert",
            "assert_equal",
            "assert_not_equal",
            "assert_failure",
            "assert_line",
            "assert_output",
            "assert_regex",
            "assert_success"
        ).associateWith { AssertionSignature("", every = true) }

    private val LANGUAGES =
        mapOf(
            "kotlin" to KOTLIN,
            "swift" to SWIFT,
            "typescript" to TYPESCRIPT,
            "python" to PYTHON,
            "lua" to signatures("assert" to "value"),
            "shell" to SHELL
        )

    private val HELPER = AssertionSignature("value value", block = "value value")

    private const val FORMAT = "f"

    /** Whether [call] starts a chain of checks, such as `assertThat(x)` or `expect(x)`. */
    fun entry(call: Call): Boolean {
        val name = call.name.substringAfterLast('.')
        return name.startsWith("assertThat") || (call.position == 0 && name == "expect")
    }

    /** Whether [call] is an assertion function, such as `assertEquals`, `XCTAssertTrue`, or `assert.ok`. */
    fun assertion(call: Call): Boolean {
        val name = call.name.substringAfterLast('.')
        val root =
            call.chain.links
                .first()
                .name
        return name.startsWith("assert") || name.startsWith("XCTAssert") ||
            (call.position == 1 && root in setOf("assert", "require"))
    }

    /**
     * The signature of the testify assertion [name], or of the assertion [name] of a [language] framework when
     * [testify] is false. A name that no framework declares, such as a test helper, compares its first two arguments
     * and its lambda.
     */
    fun of(
        language: String,
        name: String,
        testify: Boolean
    ): AssertionSignature = (if (testify) TESTIFY[name] else LANGUAGES[language]?.get(name)) ?: HELPER

    private fun signatures(vararg entries: Pair<String, String>): Map<String, AssertionSignature> =
        entries.associate { [name, parameters] -> name to AssertionSignature(parameters) }
}

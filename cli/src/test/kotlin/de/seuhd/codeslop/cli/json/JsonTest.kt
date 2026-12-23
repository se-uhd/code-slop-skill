package de.seuhd.codeslop.cli.json

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource
import org.junit.jupiter.params.provider.ValueSource

class JsonTest {
    @Test
    fun `parses objects, arrays, numbers, escapes, and literals`() {
        val value = Json.parse("""{"a": [1, 2.5, true, null], "b": "x\"\né"}""")

        assertThat(value).isEqualTo(mapOf("a" to listOf(1L, 2.5, true, null), "b" to "x\"\né"))
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("values")
    fun `parses each kind of value`(
        text: String,
        expected: Any?
    ) {
        assertThat(Json.parse(text)).isEqualTo(expected)
    }

    @Test
    fun `reads every escape of a string`() {
        assertThat(Json.parse(""""\b\f\n\r\t\/\\\"\u00e9"""")).isEqualTo("\b\u000c\n\r\t/\\\"é")
    }

    @Test
    fun `writes what it parses`() {
        val value = mapOf("decision" to "block", "reason" to "a \"b\"\n\tc", "n" to listOf(1, false))

        assertThat(Json.parse(Json.write(value))).isEqualTo(
            mapOf(
                "decision" to "block",
                "reason" to "a \"b\"\n\tc",
                "n" to listOf(1L, false)
            )
        )
    }

    @ParameterizedTest(name = "{1}")
    @MethodSource("written")
    fun `writes each kind of value as compact JSON`(
        value: Any?,
        json: String
    ) {
        assertThat(Json.write(value)).isEqualTo(json)
    }

    @Test
    fun `escapes the quote, the backslash, and the control characters of a string`() {
        assertThat(Json.write("\"\\\n\r\t\u0001 é")).isEqualTo(""""\"\\\n\r\t\u0001 é"""")
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(
        strings = [
            "", "[1,", "{\"a\" 1}", "{\"a\": 1", "{\"a\": 1,}", "[1 2]", "{1: 2}", "tru", "nul", "fals", "-", "1.2.3",
            "@", "\"a", "\"\\x\"", "\"\\u12\"", "\"\\uZZZZ\"", "\"\\"
        ]
    )
    fun `rejects text that is no JSON`(text: String) {
        assertThatThrownBy { Json.parse(text) }.isInstanceOf(Json.JsonException::class.java)
    }

    @Test
    fun `rejects text after the value`() {
        assertThatThrownBy { Json.parse("{} x") }.isInstanceOf(Json.JsonException::class.java)
    }

    @Test
    fun `reads the string values with their lines, without the member names`() {
        val text = "{\"a\": \"one\", \"b\": 1,\n\n  \"c\": [\"two\\n\",\n {\"d\": \"three\"}]}\n"

        assertThat(Json.strings(text)).containsExactly(1 to "one", 3 to "two\n", 4 to "three")
        assertThat(Json.strings("\"top\"")).containsExactly(1 to "top")
        assertThatThrownBy { Json.strings("{\"a\": \"b\",}") }.isInstanceOf(Json.JsonException::class.java)
    }

    @Test
    fun `reads arrays and objects nested deeper than the call stack reaches, and fails for an unclosed one`() {
        var array = Json.parse("[".repeat(DEPTH) + "\"x\"" + "]".repeat(DEPTH))
        var arrays = 0
        while (array is List<*>) {
            array = array.single()
            arrays++
        }
        var obj = Json.parse("{\"a\": ".repeat(DEPTH) + "[]" + "}".repeat(DEPTH))
        var objects = 0
        while (obj is Map<*, *>) {
            obj = obj["a"]
            objects++
        }

        assertThat(arrays to array).isEqualTo(DEPTH to "x")
        assertThat(objects to obj).isEqualTo(DEPTH to emptyList<Any?>())
        assertThat(Json.strings("[".repeat(DEPTH) + "\n\"x\"" + "]".repeat(DEPTH))).containsExactly(2 to "x")
        assertThatThrownBy { Json.strings("[".repeat(DEPTH)) }.isInstanceOf(Json.JsonException::class.java)
    }

    @Test
    fun `reads the members of nested objects and arrays in their order, also after an empty one`() {
        val text = "{\"a\": {\"b\": [1, {}, []], \"c\": {}}, \"d\": [[], [2]], \"e\": null}"

        assertThat(Json.parse(text)).isEqualTo(
            mapOf(
                "a" to
                    mapOf(
                        "b" to listOf(1L, emptyMap<String, Any?>(), emptyList<Any?>()),
                        "c" to emptyMap<String, Any?>()
                    ),
                "d" to listOf(emptyList<Any?>(), listOf(2L)),
                "e" to null
            )
        )
    }

    companion object {
        private const val DEPTH = 100_000

        @JvmStatic
        fun values(): List<Arguments> =
            listOf(
                Arguments.of("{}", emptyMap<String, Any?>()),
                Arguments.of("{ }", emptyMap<String, Any?>()),
                Arguments.of(" [ ] ", emptyList<Any?>()),
                Arguments.of("\t[ 1 ,\n-2 ]\r\n", listOf(1L, -2L)),
                Arguments.of(
                    "{ \"a\" : { \"b\" : [ ] } , \"c\" : 0 }",
                    mapOf("a" to mapOf("b" to emptyList<Any?>()), "c" to 0L)
                ),
                Arguments.of("1.5e3", 1500.0),
                Arguments.of("-0.25E+1", -2.5),
                Arguments.of("true", true),
                Arguments.of("false", false),
                Arguments.of("null", null),
                Arguments.of("\"a b\"", "a b")
            )

        @JvmStatic
        fun written(): List<Arguments> =
            listOf(
                Arguments.of(null, "null"),
                Arguments.of("a b", "\"a b\""),
                Arguments.of(1, "1"),
                Arguments.of(2.5, "2.5"),
                Arguments.of(true, "true"),
                Arguments.of(emptyMap<String, Any?>(), "{}"),
                Arguments.of(emptyList<Any?>(), "[]"),
                Arguments.of(mapOf("a" to 1, "b" to listOf(null, "c")), "{\"a\":1,\"b\":[null,\"c\"]}"),
                Arguments.of(mapOf(1 to setOf(2, 3)), "{\"1\":[2,3]}"),
                Arguments.of('c', "\"c\"")
            )
    }
}

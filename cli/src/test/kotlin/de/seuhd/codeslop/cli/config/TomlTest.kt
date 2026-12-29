package de.seuhd.codeslop.cli.config

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource
import org.junit.jupiter.params.provider.ValueSource
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneOffset

class TomlTest {
    @Test
    fun `reads tables, arrays of tables, and dotted keys`() {
        val config =
            Config(
                Toml.parse(
                    """
                    # a comment
                    title = "x" # a trailing comment
                    [tests]
                    exclude = ["a/**", 'b/*.kt',]
                    rules.neverfail-test.prefixes = ["MAX_"]
                    [[tests.extra]]
                    name = "one"
                    [[tests.extra]]
                    name = "two"
                    """.trimIndent()
                )
            )

        assertThat(config.string("title")).isEqualTo("x")
        assertThat(config.strings("tests.exclude")).containsExactly("a/**", "b/*.kt")
        assertThat(config.strings("tests.rules.neverfail-test.prefixes")).containsExactly("MAX_")
        assertThat(config.tables("tests.extra").map { it.string("name") }).containsExactly("one", "two")
    }

    @Test
    fun `reads numbers, booleans, inline tables, and multi-line strings`() {
        val config =
            Config(
                Toml.parse(
                    "a = 1_000\nb = -2.5\nc = true\nd = { e = 'f', g = 3 }\n" +
                        "h = \"\"\"\nline\\none\"\"\"\ni = '''raw\\n'''\n"
                )
            )

        assertThat(config.int("a")).isEqualTo(1000)
        assertThat(config.value("b")).isEqualTo(-2.5)
        assertThat(config.bool("c")).isTrue()
        assertThat(config.string("d.e")).isEqualTo("f")
        assertThat(config.int("d.g")).isEqualTo(3)
        assertThat(config.string("h")).isEqualTo("line\none")
        assertThat(config.string("i")).isEqualTo("raw\\n")
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("values")
    fun `reads each kind of value`(
        text: String,
        expected: Any?
    ) {
        assertThat(Toml.parse("a = $text\n")["a"]).isEqualTo(expected)
    }

    @Test
    fun `reads every escape of a basic string`() {
        val text = """a = "\n\t\r\b\f\"\\\u00E9\U0001F600""""

        assertThat(Toml.parse(text)["a"]).isEqualTo("\n\t\r\b\u000c\"\\é\uD83D\uDE00")
    }

    @Test
    fun `trims the first line break of a multi-line string and joins a line that ends with a backslash`() {
        val text = "a = \"\"\"\r\none \\\n   two\\tthree\"\"\"\nb = '''\nC:\\x\n'''\n"

        assertThat(Toml.parse(text)).isEqualTo(mapOf("a" to "one two\tthree", "b" to "C:\\x\n"))
    }

    @Test
    fun `reads quoted keys as one part and dotted keys with blanks as several`() {
        val text = "\"a.b\" = 1\n'c d' = 2\nx . y = 3\n"

        assertThat(Toml.parse(text)).isEqualTo(mapOf("a.b" to 1L, "c d" to 2L, "x" to mapOf("y" to 3L)))
    }

    @Test
    fun `adds keys to a table that a header opened before`() {
        val text = "[a.b]\nc = 1\n[a]\nd = 2\n"

        assertThat(Toml.parse(text)).isEqualTo(mapOf("a" to mapOf("b" to mapOf("c" to 1L), "d" to 2L)))
    }

    @Test
    fun `puts a subtable into the last entry of an array of tables`() {
        val text = "[[x]]\nn = 1\n[x.y]\nm = 2\n[[x]]\nn = 3\n"
        val first = mapOf("n" to 1L, "y" to mapOf("m" to 2L))

        assertThat(Toml.parse(text)).isEqualTo(mapOf("x" to listOf(first, mapOf("n" to 3L))))
    }

    @Test
    fun `reads lines that end with a carriage return and a line feed`() {
        assertThat(Toml.parse("a = 1\r\nb = 'x' # c\r\n")).isEqualTo(mapOf("a" to 1L, "b" to "x"))
    }

    @Test
    fun `reads an array over several lines with comments and a trailing comma`() {
        val text = "a = [\n  1, # one\n\n  2, # two\n]\n"

        assertThat(Toml.parse(text)["a"]).isEqualTo(listOf(1L, 2L))
    }

    @Test
    fun `refuses arrays and inline tables nested deeper than the call stack reaches, with their line`() {
        val array = "[".repeat(DEPTH) + "1" + "]".repeat(DEPTH)
        val table = "{ b = ".repeat(DEPTH) + "'x'" + " }".repeat(DEPTH)

        assertThat(listOf(array, table, "[".repeat(DEPTH))).allSatisfy { value ->
            assertThatThrownBy { Toml.parse("x = 1\na = $value\n") }
                .isInstanceOf(Toml.TomlException::class.java)
                .hasMessageStartingWith("line 2:")
        }
    }

    @Test
    fun `reads a date and a time as a value of its own type`() {
        val text = "at = 1979-05-27T07:32:01Z\nlocal = 1979-05-27 07:32:01\nday = 1979-05-27\ntime = 07:32:01\n"
        val day = LocalDate.of(1979, 5, 27)
        val time = LocalTime.of(7, 32, 1)

        assertThat(Toml.parse(text)).isEqualTo(
            mapOf(
                "at" to OffsetDateTime.of(day, time, ZoneOffset.UTC),
                "local" to LocalDateTime.of(day, time),
                "day" to day,
                "time" to time
            )
        )
    }

    @Test
    fun `reads arrays of inline tables and inline tables of arrays, with empty ones and trailing commas`() {
        val text = "a = [ { b = [1, [], { }], c.d = 'x' }, [ {e = 2,}, ], ]\n"

        assertThat(Toml.parse(text)["a"]).isEqualTo(
            listOf(
                mapOf("b" to listOf(1L, emptyList<Any?>(), emptyMap<String, Any?>()), "c" to mapOf("d" to "x")),
                listOf(mapOf("e" to 2L))
            )
        )
        assertThatThrownBy { Toml.parse("x = 1\na = { b = 1, b = { c = 2 } }\n") }
            .isInstanceOf(Toml.TomlException::class.java)
            .hasMessageStartingWith("line 2:")
        assertThat(
            Toml.parse("a = { b = 1, c = { b = 2 } }\n")["a"]
        ).isEqualTo(mapOf("b" to 1L, "c" to mapOf("b" to 2L)))
    }

    @Test
    fun `names the line of an error`() {
        assertThatThrownBy { Toml.parse("a = 1\na = 2\n") }
            .isInstanceOf(Toml.TomlException::class.java)
            .hasMessageStartingWith("line 2:")
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("errorLines")
    fun `names the line where the text stops being TOML`(
        text: String,
        line: Int
    ) {
        assertThatThrownBy { Toml.parse(text) }
            .isInstanceOf(Toml.TomlException::class.java)
            .hasMessageStartingWith("line $line:")
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(
        strings = [
            "a = \"x", "a = \"x\ny\"", "a = 'x", "a = 'x\ny'", "a = \"\"\"x", "a = \"\\q\"", "a = \"\\uZZZZ\"",
            "a = x", "a = 1\n[a]", "a = [1]\n[a.b]", "[a]\n[[a]]", "[a\n", "[[a]\n", "a 1\n", "a = 1 2\n",
            "a = 1 b = 2\n", "[a] b = 1\n", "[a]\n[a]\n", "a = { b = 1 }\n[a.c]\n", "a = { b = 1 }\na.c = 2\n",
            "a = [,]", "a = 010", "a = 1__0", "é = 1", "a = \"\u0001\""
        ]
    )
    fun `rejects text that is no TOML`(text: String) {
        assertThatThrownBy { Toml.parse(text) }.isInstanceOf(Toml.TomlException::class.java)
    }

    companion object {
        private const val DEPTH = 100_000

        @JvmStatic
        fun values(): List<Arguments> =
            listOf(
                Arguments.of("+1", 1L),
                Arguments.of("-1_024", -1024L),
                Arguments.of("1e3", 1000.0),
                Arguments.of("0.5", 0.5),
                Arguments.of("false", false),
                Arguments.of("'C:\\x'", "C:\\x"),
                Arguments.of("[]", emptyList<Any?>()),
                Arguments.of("[ [1, 2], ['a'] ]", listOf(listOf(1L, 2L), listOf("a"))),
                Arguments.of("{}", emptyMap<String, Any?>()),
                Arguments.of("{ a = 1, b.c = 'x' }", mapOf("a" to 1L, "b" to mapOf("c" to "x")))
            )

        @JvmStatic
        fun errorLines(): List<Arguments> =
            listOf(
                Arguments.of("a = 1\nb = 1 2\n", 2),
                Arguments.of("\n\n= 1\n", 3),
                Arguments.of("a = 1\nb = [\n1,\n2 3]\n", 4),
                Arguments.of("# c\n[a\n", 2),
                Arguments.of("a = 1\n\nb = \"\\q\"\n", 3),
                Arguments.of("[a]\nb = 1\n[c]\n[a]\nd = 1\n", 4),
                Arguments.of("a = 1\nb = tru\nc = fals\n", 2)
            )
    }
}

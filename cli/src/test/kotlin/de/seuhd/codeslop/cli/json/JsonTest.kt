package de.seuhd.codeslop.cli.json

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class JsonTest {
    @Test
    fun `parses objects, arrays, numbers, escapes, and literals`() {
        val value = Json.parse("""{"a": [1, 2.5, true, null], "b": "x\"\né"}""")

        assertThat(value).isEqualTo(mapOf("a" to listOf(1L, 2.5, true, null), "b" to "x\"\né"))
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

    @Test
    fun `rejects text after the value`() {
        assertThatThrownBy { Json.parse("{} x") }.isInstanceOf(Json.JsonException::class.java)
    }
}

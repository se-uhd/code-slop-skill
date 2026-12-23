package de.seuhd.codeslop.cli.config

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class TableKeysTest {
    private val keys =
        TableKeys.of(
            "plain" to null,
            "table" to TableKeys.of("a", "b"),
            "entries" to TableKeys.of("path", "reason"),
            "named" to TableKeys.named(TableKeys.of("enabled"))
        )

    private fun unknown(values: Map<String, Any?>): List<Pair<List<Any>, String>> =
        keys.unknown(values).map { it.path to it.key }

    @Test
    fun `names each key that no table takes with the path of its table, also in an entry of an array`() {
        val values =
            mapOf(
                "plain" to mapOf("anything" to 1L),
                "table" to mapOf("a" to 1L, "c" to 2L),
                "entries" to listOf("a glob", mapOf("path" to "x", "reson" to "typo")),
                "named" to mapOf("any-id" to mapOf("enabled" to true, "enable" to false), "other" to true),
                "extra" to mapOf("a" to 1L)
            )

        assertThat(unknown(values)).containsExactly(
            listOf("table") to "c",
            listOf("entries", 1) to "reson",
            listOf("named", "any-id") to "enable",
            emptyList<Any>() to "extra"
        )
    }

    @Test
    fun `passes the keys that each table takes, and names the keys that the table of an unknown key takes`() {
        val values = mapOf("table" to mapOf("a" to 1L, "b" to 2L), "named" to mapOf("x" to mapOf("enabled" to true)))

        assertThat(unknown(values)).isEmpty()
        assertThat(keys.unknown(mapOf("table" to mapOf("d" to 1L))).single().takes).containsExactly("a", "b")
    }
}

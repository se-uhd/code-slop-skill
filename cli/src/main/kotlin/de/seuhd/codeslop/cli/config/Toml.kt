package de.seuhd.codeslop.cli.config

import org.tomlj.TomlArray
import org.tomlj.TomlTable
import org.tomlj.TomlVersion
import org.tomlj.Toml as Tomlj

/**
 * Reads TOML 1.1.0 with tomlj (ADR 033). A table is a [Map] in the order of the text, an array is a [List], an integer
 * is a [Long], and a float is a [Double]. A date or a time is a value of `java.time`, which no getter of [Config]
 * takes, so that a key with such a value is reported as one of the wrong type.
 */
object Toml {
    /** The tables and keys of [text]. Throws [TomlException] with the line of the first error of an invalid text. */
    fun parse(text: String): Map<String, Any?> {
        val result = Tomlj.parse(text, TomlVersion.V1_1_0)
        result.errors().firstOrNull()?.let { throw TomlException("line ${it.position().line()}: ${it.message}") }
        return table(result)
    }

    class TomlException(
        message: String
    ) : IllegalArgumentException(message)

    private fun table(table: TomlTable): Map<String, Any?> = table.entrySet().associate { it.key to plain(it.value) }

    private fun plain(value: Any): Any =
        when (value) {
            is TomlTable -> table(value)
            is TomlArray -> value.toList().map(::plain)
            else -> value
        }
}

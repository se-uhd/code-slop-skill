package de.seuhd.codeslop.cli.config

/**
 * The keys that a table of a configuration takes (ADR 025), each with the keys of the table that
 * its value holds, also of each table in an array, or null for a value without keys. A table of [named] takes any key,
 * such as a rule ID or a glob, with the keys of [named] in the table at such a key. [unknown] gives each key that no
 * reader takes, so that a misspelled key and a key of an earlier release fail in the same way.
 */
class TableKeys private constructor(
    private val keys: Map<String, TableKeys?>,
    private val named: TableKeys?,
    private val names: Map<String, TableKeys> = emptyMap()
) {
    /** A [key] of the table at [path] that the table does not take, where an index names an entry of an array. */
    data class Unknown(
        val path: List<Any>,
        val key: String,
        val takes: List<String>
    ) {
        /** The finding, after [where], the name of the table at [path], such as `[comments]`. */
        fun message(where: String): String = "$where has no setting $key, only ${takes.joinToString()}."
    }

    /** The keys of [values], the table at [path], and of the tables below it that no reader takes. */
    fun unknown(
        values: Map<*, *>,
        path: List<Any> = emptyList()
    ): List<Unknown> =
        values.entries.flatMap { (key, value) ->
            val name = key.toString()
            when {
                named != null -> (names[name] ?: named).below(value, path + name)
                name in keys -> keys[name]?.below(value, path + name).orEmpty()
                else -> listOf(Unknown(path, name, keys.keys.toList()))
            }
        }

    private fun below(
        value: Any?,
        path: List<Any>
    ): List<Unknown> =
        when (value) {
            is Map<*, *> -> {
                unknown(value, path)
            }

            is List<*> -> {
                value.withIndex().flatMap { [index, entry] ->
                    (entry as? Map<*, *>)?.let { unknown(it, path + index) }.orEmpty()
                }
            }

            else -> {
                emptyList()
            }
        }

    companion object {
        /** A table that takes [keys], each with the keys of its table, or null for a value without keys. */
        fun of(vararg keys: Pair<String, TableKeys?>): TableKeys = TableKeys(keys.toMap(), null)

        /** A table that takes [keys], each with a value without keys. */
        fun of(vararg keys: String): TableKeys = TableKeys(keys.associateWith { null }, null)

        /** A table that takes any key, with the keys of [names] at a key that it holds and [named] at any other key. */
        fun named(
            named: TableKeys,
            names: Map<String, TableKeys> = emptyMap()
        ): TableKeys = TableKeys(emptyMap(), named, names)
    }
}

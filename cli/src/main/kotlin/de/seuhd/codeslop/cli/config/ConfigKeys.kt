package de.seuhd.codeslop.cli.config

/**
 * The tables and keys of the configuration file that the commands and the skills read (ADR 025). `[rules]` takes any
 * key, and `RuleSwitches` checks that such a key is a rule ID. The options of the two Markdown rules count only in the
 * table of their rule. Each other key is a finding of [problems], also a key of an earlier release, which no message
 * names by its successor.
 */
object ConfigKeys {
    /** The key of the custom build tags whose Go test files may sleep and only log (ADR 005). */
    const val BUILD_TAGS = "tests.go.exempt-build-tags"

    private val RULE = arrayOf("enabled", "reason", "exclude", "min-words", "prefixes")

    private val RULES =
        TableKeys.named(
            TableKeys.of(*RULE),
            mapOf(
                "keep-a-changelog" to TableKeys.of(*RULE, "last-unchecked-release"),
                "architecture-decision-record" to TableKeys.of(*RULE, "template", "min-options", "max-options")
            )
        )

    private val KEYS =
        TableKeys.of(
            "tests" to
                TableKeys.of(
                    "include" to null,
                    "exclude" to TableKeys.of("path", "reason"),
                    "data" to null,
                    "baseline" to null,
                    "heuristics" to null,
                    "queries" to TableKeys.of("calls", "present", "reason"),
                    "bats" to TableKeys.of("bash" to null, "bash-files" to null),
                    "go" to TableKeys.of("exempt-build-tags", "reason")
                ),
            "rules" to RULES,
            "suppressions" to TableKeys.of("after"),
            "markdown" to TableKeys.of("exclude"),
            "comments" to
                TableKeys.of(
                    "languages",
                    "exclude",
                    "rules",
                    "adr-directory",
                    "adr-repositories",
                    "references",
                    "reference-lines",
                    "max-reference-lines",
                    "external-prefix",
                    "max-doc-lines",
                    "max-package-lines",
                    "max-line-length",
                    "count-blank-doc-lines",
                    "directives",
                    "directive-exempts-group"
                ),
            "review" to
                TableKeys.of(
                    "required" to null,
                    "exempt" to TableKeys.of("path", "lines"),
                    "remotes" to null,
                    "short-lines" to null,
                    "instructions" to null
                ),
            "install" to TableKeys.of("skills", "skills-dir", "plugin-dir"),
            "hook" to
                TableKeys.of(
                    "markdown",
                    "comments",
                    "tests",
                    "stop",
                    "stop-texts",
                    "review-documents",
                    "git-hooks-path"
                ),
            "tools" to TableKeys.of("declined" to TableKeys.of("tool", "reason"))
        )

    /** The keys of [values] that no reader takes, in the table [table] and below it, or in the whole configuration. */
    fun unknown(
        values: Map<String, Any?>,
        table: String? = null
    ): List<TableKeys.Unknown> =
        if (table == null) {
            KEYS.unknown(values)
        } else {
            KEYS.unknown(mapOf(table to values[table])).filter { it.path.isNotEmpty() }
        }

    /**
     * The findings of the keys of [values] that no reader takes ([unknown]). Each finding starts with [source], the
     * path of the configuration file, when it is given.
     */
    fun problems(
        values: Map<String, Any?>,
        source: String? = null,
        table: String? = null
    ): List<String> =
        unknown(values, table).map { key ->
            val where = where(key.path)
            when {
                where == null -> key.message(source ?: Config.FILE_NAMES.first())
                source == null -> key.message(where)
                else -> "$source: ${key.message(where)}"
            }
        }

    private fun where(path: List<Any>): String? {
        val entry = path.withIndex().firstOrNull { it.value is Int }
        return when {
            path.isEmpty() -> {
                null
            }

            entry == null -> {
                "[${path.joinToString(".")}]"
            }

            else -> {
                val table = path.take(entry.index - 1).joinToString(".")
                "Entry ${entry.value as Int + 1} of [$table] ${path[entry.index - 1]}"
            }
        }
    }
}

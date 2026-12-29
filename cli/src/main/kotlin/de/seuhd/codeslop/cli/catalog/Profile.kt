package de.seuhd.codeslop.cli.catalog

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml

/**
 * A profile from `profiles/<language>/<framework>/profile.toml`, which states how the rules appear in one
 * framework of one language. It applies to a test file of its language that contains one of its [markers], or to every
 * test file of the language when it has neither markers nor build markers. It also applies to every test file when a
 * build file of the repository matches one of its [buildMarkers].
 */
data class Profile(
    val id: String,
    val language: String,
    /** `tests` for a profile of the test rule set, which `scan-tests` applies, or `comments` for the comment check. */
    val kind: String,
    val markers: List<Regex>,
    val buildMarkers: List<BuildMarker>,
    /** The rules and variations that the profile shows with examples. */
    val entries: List<Ref>,
    /**
     * The rules and variations that the profile declares not applicable. In an [everyFile] profile, they hold for the
     * whole language.
     */
    val notApplicable: List<Ref>,
    val config: Config,
    /** What `diff` counts for `workaround` when a test file of the profile changes, from the table `[diff]`. */
    val diff: Diff = Diff.of(config.table(DIFF)),
    /** The queries in `[queries]`, which `fragile-test` uses to find checks of absence. */
    val searches: Queries = Queries.of(config.table(SEARCHES)),
    /**
     * The calls that state expectations of the test doubles, from the table `[doubles]`. They do not hold test inputs.
     */
    val doubles: Doubles = Doubles.of(config.table(DOUBLES))
) {
    /** Whether the profile applies to every test file of its language, because it has no markers. */
    val everyFile: Boolean get() = markers.isEmpty() && buildMarkers.isEmpty()

    /** The framework of the profile, which is the last part of its ID, such as `junit5`. */
    val framework: String get() = id.substringAfter('/')

    /** The names of the framework and its tools that the profile adds to the ID, from the key `names`. */
    val names: List<String> get() = config.strings("names").orEmpty()

    data class BuildMarker(
        val file: String,
        val contains: Regex
    )

    /**
     * An entry of the profile that names the rule ID [id], and the [variation] by its title where several variations
     * report that rule ID.
     */
    data class Ref(
        val id: String,
        val variation: String? = null
    ) {
        /** Whether this entry names [rule], a rule or a variation, as [rules] are those that report its ID. */
        fun names(
            rule: CatalogRule,
            rules: List<CatalogRule>
        ): Boolean =
            id == rule.id &&
                (variation == rule.title || (variation == null && rules.count { it.variationOf != null } <= 1))
    }

    /**
     * The syntax of a framework that `diff` counts for `workaround` in a change, with `^` and `$` matching at a line.
     * Each match of [assertions] in the code of a test file is an assertion, and each match of [skips] is a skip, which
     * counts unless a `SkipDetector` accepts its reason. A change must not lower or remove a threshold: a number in one
     * of the [buildFiles], globs of scripts with names of their own, whose name marks a threshold, or one of the
     * [thresholds] of a tool. A change can also give a system test one of the [backDoors].
     */
    data class Diff(
        val assertions: List<Regex>,
        val skips: List<Regex>,
        val buildFiles: List<String>,
        val thresholds: List<ToolThresholds> = emptyList(),
        val backDoors: BackDoors = BackDoors(emptyList(), emptyList())
    ) {
        /** Whether the profile lists what a test file can lose in a change, so that it covers a rule of `diff`. */
        val declared: Boolean get() = assertions.isNotEmpty() || skips.isNotEmpty()

        companion object {
            /** Reads the table [config], the `[diff]` of a profile. */
            fun of(config: Config): Diff =
                Diff(
                    config.strings("assertions").orEmpty().map { Regex(it, RegexOption.MULTILINE) },
                    config.strings("skips").orEmpty().map { Regex(it, RegexOption.MULTILINE) },
                    config.strings("build-files").orEmpty(),
                    config.tables("thresholds").map { tool ->
                        ToolThresholds(tool.strings("files").orEmpty(), tool.strings("keys").orEmpty().map(::Regex))
                    },
                    config.table("back-doors").let { table ->
                        BackDoors(
                            table.strings("files").orEmpty(),
                            table.strings("syntax").orEmpty().map { Regex(it, RegexOption.MULTILINE) }
                        )
                    }
                )
        }
    }

    /** The thresholds that a tool reads from its [files], globs, each at a key path that one of the [keys] matches. */
    data class ToolThresholds(
        val files: List<String>,
        val keys: List<Regex>
    )

    /** The [syntax] that gives a system test, a file that one of the globs [files] matches, a component or a store. */
    data class BackDoors(
        val files: List<String>,
        val syntax: List<Regex>
    )

    /**
     * The queries of a library. A call whose name matches [calls], such as `queryByText` of Testing Library, is a
     * query for the texts of its arguments. A matcher in [present], such as `toBeInTheDocument`, passes when the
     * query finds its text. With `.not` before such a matcher, `fragile-test` reads a check of absence.
     */
    data class Queries(
        val calls: List<Regex>,
        val present: Set<String>
    ) {
        /** Whether the call [name] is a query for the text of its first argument. */
        fun searches(name: String): Boolean = calls.any { it.matches(name) }

        /** These queries together with those of [other]. */
        operator fun plus(other: Queries): Queries = Queries(calls + other.calls, present + other.present)

        companion object {
            val NONE = Queries(emptyList(), emptySet())

            /** Reads the table [config], the `[queries]` of a profile. */
            fun of(config: Config): Queries =
                Queries(
                    config.strings("calls").orEmpty().map(::Regex),
                    config.strings("present").orEmpty().toSet()
                )
        }
    }

    /**
     * The calls with which the test doubles of a framework state a call that they expect of the system under test, such
     * as `On` of testify. A text in the arguments or the lambda of a call in [checks] is part of the expectation. So is
     * a text in a later call of its chain up to a call in [results], such as `Return`, which sets the result of the
     * double. `fragile-test` does not read a text of an expectation as a test input.
     */
    data class Doubles(
        val checks: List<Regex>,
        private val results: List<Regex>
    ) {
        /** Whether the call [name] starts an expectation of a test double. */
        fun checks(name: String): Boolean = checks.any { it.matches(name) }

        /** Whether the call [name] sets the result of a test double and so ends an expectation. */
        fun results(name: String): Boolean = results.any { it.matches(name) }

        /** These calls together with those of [other]. */
        operator fun plus(other: Doubles): Doubles = Doubles(checks + other.checks, results + other.results)

        companion object {
            val NONE = Doubles(emptyList(), emptyList())

            /** Reads the table [config], the `[doubles]` of a profile. */
            fun of(config: Config): Doubles =
                Doubles(
                    config.strings("checks").orEmpty().map(::Regex),
                    config.strings("results").orEmpty().map(::Regex)
                )
        }
    }

    companion object {
        fun load(resources: Resources): List<Profile> =
            resources.list("profiles").filterKeys { it.endsWith("/profile.toml") }.map { [name, text] ->
                val config = Config(Toml.parse(text))
                val id = name.removeSuffix("/profile.toml")
                Profile(
                    id = id,
                    language = id.substringBefore('/'),
                    kind = config.string("kind") ?: TESTS,
                    markers = config.strings("markers").orEmpty().map(::Regex),
                    buildMarkers =
                        config.tables("build").map {
                            BuildMarker(it.string("file").orEmpty(), Regex(it.string("contains").orEmpty()))
                        },
                    entries = config.tables("rule").mapNotNull(::ref),
                    notApplicable = config.tables("not-applicable").mapNotNull(::ref),
                    config = config
                )
            }

        private fun ref(entry: Config): Ref? = entry.string("id")?.let { Ref(it, entry.string("variation")) }

        val bundled: List<Profile> by lazy { load(Resources.bundled()) }

        /** The kind of the profiles of the test rule set. */
        const val TESTS = "tests"

        private const val DIFF = "diff"
        private const val SEARCHES = "queries"
        private const val DOUBLES = "doubles"
    }
}

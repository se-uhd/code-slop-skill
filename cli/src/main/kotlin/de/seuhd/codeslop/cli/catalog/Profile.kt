package de.seuhd.codeslop.cli.catalog

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml

/**
 * How the general rules appear in one framework of one language, as `profiles/<language>/<framework>/profile.toml`
 * describes it. The profile applies to a test file of its language that contains one of its [markers], and to every
 * test file of the language when it has none. It applies to every test file when a build file of the repository
 * matches one of its [buildMarkers].
 */
data class Profile(
    val id: String,
    val language: String,
    /** `tests` for a profile of the test catalog, which the scanner applies, or `comments` for the comment check. */
    val kind: String,
    val markers: List<Regex>,
    val buildMarkers: List<BuildMarker>,
    /** The keys of the rules that the profile shows with examples. */
    val entries: List<String>,
    /**
     * The keys of the rules that do not apply, with a reason. Those of an [everyFile] profile hold for its language.
     */
    val notApplicable: List<String>,
    val config: Config,
    /** What `change-weakens-test` counts in a change of a test file of the profile, from the table `[diff]`. */
    val diff: Diff = Diff.of(config.table(DIFF)),
    /**
     * The searches of a text that `repeats-production-text` reads for its checks of absence, from the table
     * `[searches]`.
     */
    val searches: Searches = Searches.of(config.table(SEARCHES))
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
     * The syntax of a framework that `change-weakens-test` counts in a change. Each match of [assertions] in the code
     * of a test file is an assertion, and each match of [skips] is a skip, with `^` and `$` at the lines. [buildFiles]
     * are the globs of the build files of its tools whose thresholds a change must not lower. [thresholds] match the
     * paths of the keys of the thresholds of its tools whose names hold no word of a threshold, such as `lines` of nyc.
     */
    data class Diff(
        val assertions: List<Regex>,
        val skips: List<Regex>,
        val buildFiles: List<String>,
        val thresholds: List<Regex> = emptyList()
    ) {
        /** Whether the profile names what a test file loses in a change, so that it covers a rule checked by `diff`. */
        val declared: Boolean get() = assertions.isNotEmpty() || skips.isNotEmpty()

        companion object {
            /** The syntax of the table [config], the `[diff]` of a profile. */
            fun of(config: Config): Diff =
                Diff(
                    config.strings("assertions").orEmpty().map { Regex(it, RegexOption.MULTILINE) },
                    config.strings("skips").orEmpty().map { Regex(it, RegexOption.MULTILINE) },
                    config.strings("build-files").orEmpty(),
                    config.strings("thresholds").orEmpty().map(::Regex)
                )
        }
    }

    /**
     * The searches of a library. A call whose name matches [calls] searches the text of its first argument, such as
     * `queryByText` of Testing Library. A matcher of [present], such as `toBeInTheDocument`, passes when the search
     * finds its text. With `.not` before such a matcher, `repeats-production-text` reads the check as one of absence.
     */
    data class Searches(
        val calls: List<Regex>,
        val present: Set<String>
    ) {
        /** Whether the call [name] searches the text of its first argument. */
        fun searches(name: String): Boolean = calls.any { it.matches(name) }

        /** The searches of these and of [other]. */
        operator fun plus(other: Searches): Searches = Searches(calls + other.calls, present + other.present)

        companion object {
            val NONE = Searches(emptyList(), emptySet())

            /** The searches of the table [config], the `[searches]` of a profile. */
            fun of(config: Config): Searches =
                Searches(
                    config.strings("calls").orEmpty().map(::Regex),
                    config.strings("present").orEmpty().toSet()
                )
        }
    }

    companion object {
        fun load(resources: Resources): List<Profile> =
            resources.list("profiles").filterKeys { it.endsWith("/profile.toml") }.map { (name, text) ->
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
                    entries = config.tables("rule").mapNotNull { it.string("id") },
                    notApplicable = config.tables("not-applicable").mapNotNull { it.string("id") },
                    config = config
                )
            }

        val bundled: List<Profile> by lazy { load(Resources.bundled()) }

        /** The kind of the profiles of the test catalog. */
        const val TESTS = "tests"

        private const val DIFF = "diff"
        private const val SEARCHES = "searches"
    }
}

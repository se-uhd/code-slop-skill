package de.seuhd.codeslop.cli.catalog

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml

/**
 * How the general rules appear in one framework of one language, as `profiles/<language>/<framework>/profile.toml`
 * describes it. The profile applies to a test file of its language that contains one of its [markers], to every test
 * file of the language when it has none, and to every test file when a build file of the repository matches one of
 * its [buildMarkers].
 */
data class Profile(
    val id: String,
    val language: String,
    /** `tests` for a profile of the test catalog, which the scanner applies, or `comments` for the comment check. */
    val kind: String,
    val markers: List<Regex>,
    val buildMarkers: List<BuildMarker>,
    /** The IDs of the rules that the profile shows with examples. */
    val entries: List<String>,
    /** The IDs of the rules that do not apply in this framework, each with a reason in the file. */
    val notApplicable: List<String>,
    val config: Config
) {
    data class BuildMarker(
        val file: String,
        val contains: Regex
    )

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
    }
}

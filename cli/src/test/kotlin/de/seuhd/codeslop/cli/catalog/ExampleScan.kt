package de.seuhd.codeslop.cli.catalog

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.tests.Baseline
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.Scanner
import java.nio.file.Files
import java.nio.file.Path

/**
 * One example of a profile entry for one detector, such as the bad example of `assertion-without-check` in
 * `kotlin/assertj`.
 */
data class Example(
    val detector: Detector,
    val profile: Profile,
    val entry: Config
) {
    override fun toString(): String = "${detector.javaClass.simpleName} in ${profile.id}"

    companion object {
        /** The entries of each detector: those in its profile, or for `*`, those in every profile with its rule. */
        fun of(
            detectors: List<Detector>,
            profiles: List<Profile>
        ): List<Example> =
            detectors.flatMap { detector ->
                profiles
                    .filter { detector.profile == Detector.ANY || it.id == detector.profile }
                    .flatMap { profile ->
                        profile.config
                            .tables("rule")
                            .filter { it.string("id") == detector.rule }
                            .map { Example(detector, profile, it) }
                    }
            }
    }
}

/**
 * Runs the examples of a profile through [Scanner] in a directory. Each example becomes a test file at the example path
 * of its language adapter, after the profile header. The scanner then selects the profiles as it does in a repository,
 * and the configuration follows the convention of a rule that states one.
 */
class ExampleScan(
    private val profiles: List<Profile>,
    private val languages: List<LanguageAdapter>,
    private val catalog: Catalog
) {
    /** The finding lines for the rule of [example] in its bad or good [kind], from its detector alone. */
    fun lines(
        dir: Path,
        example: Example,
        kind: String
    ): List<Int> {
        val language =
            languages.firstOrNull { it.id == example.profile.language }
                ?: error("${example.profile.language} has no language adapter")
        val path = language.exampleTestPath ?: error("the adapter of ${language.id} names no example test path")
        val header = example.profile.config.string("header")
        val files =
            listOfNotNull(
                path to listOfNotNull(header, example.entry.string(kind)).joinToString("\n"),
                example.entry.string("production-path")?.let { it to example.entry.string("production")!! }
            )
        files.forEach { (file, text) ->
            Files.createDirectories(dir.resolve(file).parent)
            Files.writeString(dir.resolve(file), text)
        }
        val rule = example.detector.rule
        val convention = catalog[rule]?.config?.string("convention") != null
        val config = if (convention) Config(mapOf("tests" to mapOf("conventions" to listOf(rule)))) else Config.EMPTY
        val scanner =
            Scanner(dir, config, catalog, profiles, listOf(example.detector), languages, files.map { it.first })
        val result = scanner.scan(listOf(path), Baseline(emptyMap()))
        return (result.errors + result.candidates).filter { it.rule == example.detector.rule }.map { it.line }
    }
}

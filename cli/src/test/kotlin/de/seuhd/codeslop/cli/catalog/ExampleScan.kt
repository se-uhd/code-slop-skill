package de.seuhd.codeslop.cli.catalog

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.tests.Baseline
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.Scanner
import java.nio.file.Files
import java.nio.file.Path

/**
 * One entry of a profile with a bad and a good example, such as `neverfail-test` in `kotlin/assertj`, with the
 * [detectors] of its rule ID for that profile and for every language.
 */
data class Example(
    val profile: Profile,
    val entry: Config,
    val detectors: List<Detector>
) {
    /** The rule ID that the entry names. */
    val rule: String get() = entry.string("id").orEmpty()

    override fun toString(): String = "${profile.id}: $rule" + entry.string("variation")?.let { " ($it)" }.orEmpty()

    companion object {
        /** The entries of the profiles that a detector of their rule ID serves, each with these detectors. */
        fun of(
            detectors: List<Detector>,
            profiles: List<Profile>
        ): List<Example> =
            profiles.flatMap { profile ->
                profile.config.tables("rule").mapNotNull { entry ->
                    val serving =
                        detectors.filter {
                            it.rule == entry.string("id") && (it.profile == Detector.ANY || it.profile == profile.id)
                        }
                    serving.takeIf { it.isNotEmpty() }?.let { Example(profile, entry, it) }
                }
            }
    }
}

/**
 * Runs the examples of a profile through [Scanner] in a directory. Each example becomes a test file at the example path
 * of its language adapter, after the profile header. [Scanner] then selects the profiles as it does in a repository,
 * and the configuration follows the convention of a rule that states one.
 */
class ExampleScan(
    private val profiles: List<Profile>,
    private val languages: List<LanguageAdapter>,
    private val catalog: Catalog
) {
    /** The lines of the findings of the rule ID of [example] in its bad or good [kind], from [detectors] alone. */
    fun lines(
        dir: Path,
        example: Example,
        kind: String,
        detectors: List<Detector> = example.detectors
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
        files.forEach { [file, text] ->
            Files.createDirectories(dir.resolve(file).parent)
            Files.writeString(dir.resolve(file), text)
        }
        val rule = example.rule
        val config = Config(mapOf("rules" to mapOf(rule to true)))
        val scanner = Scanner(dir, config, catalog, profiles, detectors, languages, files.map { it.first })
        val result = scanner.scan(listOf(path), Baseline(emptyMap()))
        return (result.errors + result.candidates).filter { it.rule == rule }.map { it.line }
    }
}

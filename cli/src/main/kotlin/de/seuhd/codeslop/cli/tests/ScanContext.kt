package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.catalog.Profile
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.util.Git
import de.seuhd.codeslop.cli.util.Glob
import java.nio.file.Files
import java.nio.file.Path

/**
 * What the detectors of one scan share: the root of the repository, the configuration of each rule, the profiles that
 * apply, and an index of the production files, which some detectors compare with the tests.
 */
class ScanContext(
    val root: Path,
    val config: Config,
    val testFiles: TestFiles,
    private val profiles: List<Profile>,
    files: List<String>? = null,
    private val languages: List<LanguageAdapter> = Languages.all
) {
    /** The files that Git tracks or that are new and not ignored, relative to the root, unless a caller names them. */
    val repositoryFiles: List<String> by lazy {
        files ?: Git
            .run(root, "ls-files", "--cached", "--others", "--exclude-standard")
            ?.lines()
            ?.filter { it.isNotBlank() }
            ?.distinct()
            .orEmpty()
    }

    private val production = mutableMapOf<String, List<SourceFile>>()
    private val phrases = mutableMapOf<String, Set<String>>()

    /** The profiles that the build files of the repository declare. */
    private val declaredProfiles: Set<String> by lazy {
        profiles
            .filter { profile ->
                profile.buildMarkers.any { marker ->
                    val glob = Glob(marker.file)
                    repositoryFiles.filter { glob.matches(it) }.any {
                        read(it)?.let(marker.contains::containsMatchIn) ==
                            true
                    }
                }
            }.map { it.id }
            .toSet()
    }

    /** The configuration of the rule [id], from the table `[tests.rules.<id>]`. */
    fun ruleConfig(id: String): Config = config.table("tests.rules.$id")

    /** Whether the profile [id] applies to [file]: by a marker in the file, by a build file, or for the language. */
    fun applies(
        id: String,
        file: SourceFile
    ): Boolean {
        val profile =
            profiles.firstOrNull { it.id == id && it.kind == Profile.TESTS && it.language == file.language.id }
                ?: return false
        val marked = profile.markers.any { it.containsMatchIn(file.text) }
        return marked || profile.everyFile || profile.id in declaredProfiles
    }

    /** The text of [path] relative to the root, or null when it cannot be read. */
    fun read(path: String): String? {
        val file = root.resolve(path)
        val readable = Files.isRegularFile(file) && Files.size(file) <= MAX_FILE_SIZE
        return if (readable) runCatching { Files.readString(file) }.getOrNull() else null
    }

    /** The production files of the language [language]. */
    fun production(language: String): List<SourceFile> =
        production.getOrPut(language) {
            val adapter = languages.firstOrNull { it.id == language } ?: return@getOrPut emptyList()
            repositoryFiles
                .filter { Languages.of(it, languages) == adapter && testFiles.isProduction(it) }
                .mapNotNull { path -> read(path)?.let { SourceFile(path, adapter, it) } }
        }

    /** The normalized phrases of the string literals of the production files of [language]. */
    fun productionPhrases(language: String): Set<String> =
        phrases.getOrPut(language) {
            production(language)
                .flatMap { file -> file.strings.flatMap { Phrases.fragments(file.text.substring(it.range)) } }
                .toSet()
        }

    private companion object {
        const val MAX_FILE_SIZE = 2_000_000L
    }
}

package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.catalog.Profile
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.util.Git
import de.seuhd.codeslop.cli.util.Glob
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import kotlin.io.path.invariantSeparatorsPathString

/**
 * What the detectors of one scan share: the root of the repository, the configuration of each rule, the profiles that
 * apply, and an index of the production files, which some detectors compare with the tests.
 */
class ScanContext(
    val root: Path,
    val config: Config,
    val testFiles: TestFiles,
    val profiles: List<Profile>,
    files: List<String>? = null,
    private val languages: List<LanguageAdapter> = Languages.all
) {
    /** Whether the root is outside a Git working tree or Git is missing, so that [repositoryFiles] come from disk. */
    var fromDisk = false
        private set

    /**
     * The files that Git tracks or that are new and not ignored, relative to the root, unless a caller names them.
     * Outside a Git working tree, or without Git, the files on disk without the generated ones.
     */
    val repositoryFiles: List<String> by lazy {
        files ?: Git
            .paths(root, "ls-files", "-z", "--cached", "--others", "--exclude-standard")
            ?.distinct()
            ?: diskFiles().also { fromDisk = true }
    }

    private fun diskFiles(): List<String> {
        val found = mutableListOf<String>()
        if (!Files.isDirectory(root)) return found
        Files.walkFileTree(
            root,
            object : SimpleFileVisitor<Path>() {
                override fun preVisitDirectory(
                    dir: Path,
                    attributes: BasicFileAttributes
                ): FileVisitResult {
                    val relative = root.relativize(dir).invariantSeparatorsPathString
                    val skipped = dir.fileName?.toString() == ".git" || testFiles.isGenerated("$relative/x")
                    return if (skipped && dir != root) FileVisitResult.SKIP_SUBTREE else FileVisitResult.CONTINUE
                }

                override fun visitFile(
                    file: Path,
                    attributes: BasicFileAttributes
                ): FileVisitResult {
                    if (attributes.isRegularFile) found += root.relativize(file).invariantSeparatorsPathString
                    return FileVisitResult.CONTINUE
                }
            }
        )
        return found.sorted()
    }

    private val production = mutableMapOf<String, List<SourceFile>>()
    private val productionPaths: Map<String, List<String>> by lazy {
        repositoryFiles
            .mapNotNull { path -> testFiles.production(path)?.let { it.id to path } }
            .groupBy({ it.first }, { it.second })
    }
    private val phrases = mutableMapOf<String, Set<Phrase>>()

    /** The data files of the production code, whose values [productionPhrases] holds. */
    val data: DataFiles by lazy { DataFiles(repositoryFiles, testFiles, config, ::read) }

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

    /** The functions of the tests in the files of the repository on disk. */
    val functions: TestFunctions by lazy { TestFunctions(testFiles, { repositoryFiles }, ::read) }

    /** The configuration of the rule [id], from the table `[tests.rules.<id>]`. */
    fun ruleConfig(id: String): Config = config.table("tests.rules.$id")

    /**
     * Whether the profile [id] applies to [file]: by a marker in the file, by a build file, or for the language. To a
     * [support] file of the tests, which names no framework, each profile of its language applies.
     */
    fun applies(
        id: String,
        file: SourceFile,
        support: Boolean = false
    ): Boolean {
        val profile =
            profiles.firstOrNull { it.id == id && it.kind == Profile.TESTS && it.language == file.language.id }
                ?: return false
        val marked = profile.markers.any { it.containsMatchIn(file.text) }
        return support || marked || profile.everyFile || profile.id in declaredProfiles
    }

    /** The profiles of the tests that apply to [file], as [applies] decides. */
    fun testProfiles(file: SourceFile): List<Profile> = profiles.filter { applies(it.id, file) }

    /**
     * The text of [path] relative to the root, or null when it cannot be read. A byte that is no UTF-8 becomes the
     * replacement character, so that a file in another encoding is still scanned.
     */
    fun read(path: String): String? {
        val file = root.resolve(path)
        val readable = Files.isRegularFile(file) && Files.size(file) <= MAX_FILE_SIZE
        return if (readable) runCatching { String(Files.readAllBytes(file), Charsets.UTF_8) }.getOrNull() else null
    }

    /** Whether [path] relative to the root is a symbolic link, which the scan skips. */
    fun link(path: String): Boolean = Files.isSymbolicLink(root.resolve(path))

    /** Whether [path] relative to the root exists, also as a symbolic link that leads nowhere. */
    fun exists(path: String): Boolean = Files.exists(root.resolve(path), LinkOption.NOFOLLOW_LINKS)

    /** The production files of the language [language]. */
    fun production(language: String): List<SourceFile> =
        production.getOrPut(language) {
            val adapter = languages.firstOrNull { it.id == language } ?: return@getOrPut emptyList()
            productionPaths[language].orEmpty().mapNotNull { path -> read(path)?.let { SourceFile(path, adapter, it) } }
        }

    /**
     * The normalized phrases of the string literals of the production files that a test of [language] runs, without
     * documentation, and of the values of the data files that they name. These are the files of [language] and of each
     * language that names it in `testedThrough`, such as the modules of jq for a test of the shell.
     */
    fun productionPhrases(language: String): Set<Phrase> =
        phrases.getOrPut(language) {
            val tested = languages.filter { language in it.testedThrough }.map { it.id }
            val files = (listOf(language) + tested).flatMap { production(it) }
            (files.flatMap(Phrases::of) + data.of(files).flatMap(data::phrases)).toSet()
        }

    /** The production phrases of [language] with at least [minWords] words, indexed once per scan. */
    fun phraseIndex(
        language: String,
        minWords: Int
    ): PhraseIndex =
        shared("phrases:$language:$minWords") {
            PhraseIndex(productionPhrases(language).filter { Phrases.words(it.text) >= minWords }, minWords)
        }

    /**
     * The value of [key] that [compute] gives once per scan, such as an index of the production files that the
     * detectors of every test file read. A full scan thus stays linear in the size of the repository.
     */
    @Suppress("UNCHECKED_CAST")
    fun <T : Any> shared(
        key: String,
        compute: () -> T
    ): T = values.getOrPut(key, compute) as T

    private val values = mutableMapOf<String, Any>()

    private companion object {
        const val MAX_FILE_SIZE = 2_000_000L
    }
}

/**
 * The searches of a text of the profiles that apply to [file] and of `[tests.searches]` of the configuration, which
 * `repeats-production-text` reads for its checks of absence. The searches of the configuration apply to every test
 * file.
 */
fun ScanContext.searches(file: SourceFile): Profile.Searches =
    testProfiles(file).fold(shared(SearchSettings.TABLE) { SearchSettings.of(config) }) { all, profile ->
        all + profile.searches
    }

/**
 * The searches of a text of every profile of [language] and of `[tests.searches]`. They hold the profiles that do not
 * apply to a file as well, such as the queries of Testing Library in a test of `node:test`.
 */
fun ScanContext.searchesOf(language: String): Profile.Searches =
    shared("searches:$language") {
        profiles.filter { it.language == language }.fold(SearchSettings.of(config)) { all, profile ->
            all + profile.searches
        }
    }

/** The expectations of the test doubles of the profiles that apply to [file], whose texts are no test inputs. */
fun ScanContext.doubles(file: SourceFile): Profile.Doubles =
    testProfiles(file).fold(Profile.Doubles.NONE) { all, profile -> all + profile.doubles }

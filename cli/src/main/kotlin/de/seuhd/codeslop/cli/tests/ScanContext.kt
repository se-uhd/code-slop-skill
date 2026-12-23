package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.catalog.Profile
import de.seuhd.codeslop.cli.catalog.RuleSwitches
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.util.Git
import de.seuhd.codeslop.cli.util.Glob
import de.seuhd.codeslop.cli.util.RepositoryPaths
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import kotlin.io.path.invariantSeparatorsPathString

/**
 * The state that the detectors of one scan share: the repository root, the configuration of each rule, the profiles
 * that apply, and an index of the production files, which some detectors compare with the tests. [leftOut] marks the
 * vendored copies (GLOSSARY.md), which do not hold test functions.
 */
class ScanContext(
    val root: Path,
    val config: Config,
    val testFiles: TestFiles,
    val profiles: List<Profile>,
    files: List<String>? = null,
    private val languages: List<LanguageAdapter> = Languages.all,
    private val leftOut: (String) -> Boolean = { false }
) {
    /** Whether the root is outside a Git working tree or Git is missing, so that [repositoryFiles] come from disk. */
    var fromDisk = false
        private set

    /**
     * The files that Git tracks or that are new and not ignored, relative to the root, unless the caller passes them.
     * Outside a Git working tree, or without Git, the files on disk except the generated ones.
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

    /** The data files. Their values are part of [productionPhrases]. */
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

    /** The test functions in the repository files on disk. */
    val functions: TestFunctions by lazy { TestFunctions(testFiles, { repositoryFiles }, sources::of, leftOut) }

    /** The source files of the scan, each lexed once, so that the rules share their tokens and shell commands. */
    val sources = SourceFiles(::read)

    /** Which rules `[rules]` turns on or off (ADR 021). */
    val switches: RuleSwitches by lazy { RuleSwitches(config) }

    /** The options of the rule [id], from the table `[rules.<id>]`. */
    fun ruleConfig(id: String): Config = switches.options(id)

    /**
     * Whether the profile [id] applies to [file] through a marker in the file, a build file, or the language. Every
     * profile of its language applies to a [support] file, which does not name a framework.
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

    /** The test profiles that apply to [file], as [applies] decides. */
    fun testProfiles(file: SourceFile): List<Profile> = profiles.filter { applies(it.id, file) }

    /**
     * The text of [path], relative to the root, or null when the file cannot be read or has a symbolic link on its
     * path. With [strict], an unreadable file without a link on its path throws. Invalid UTF-8 bytes become the
     * replacement character, so that the scan still reads a file in another encoding.
     */
    fun read(
        path: String,
        strict: Boolean = false
    ): String? {
        val file = root.resolve(path)
        val regular = !link(path) && Files.isRegularFile(file)
        val text = if (regular) runCatching { String(Files.readAllBytes(file), Charsets.UTF_8) }.getOrNull() else null
        check(text != null || !regular || !strict) { "it cannot be read in the working tree" }
        return text
    }

    /** Whether [path] relative to the root has a symbolic link on its path, which the scan skips. */
    fun link(path: String): Boolean = RepositoryPaths.link(root, path) != null

    /** Whether [path] relative to the root exists, including as a broken symbolic link. */
    fun exists(path: String): Boolean = Files.exists(root.resolve(path), LinkOption.NOFOLLOW_LINKS)

    /** The production files of the language [language]. */
    fun production(language: String): List<SourceFile> =
        production.getOrPut(language) {
            val adapter = languages.firstOrNull { it.id == language } ?: return@getOrPut emptyList()
            productionPaths[language].orEmpty().mapNotNull { path -> read(path)?.let { SourceFile(path, adapter, it) } }
        }

    /**
     * The normalized phrases in the string literals, without documentation, of the production files that a test in
     * [language] runs, and in the values of the data files that those files name. These are the files in [language] and
     * in each language that its adapter lists in `alsoRuns`, such as jq modules for a shell test.
     */
    fun productionPhrases(language: String): Set<Phrase> =
        phrases.getOrPut(language) {
            val runs = languages.firstOrNull { it.id == language }?.alsoRuns.orEmpty()
            val files = (listOf(language) + runs).flatMap { production(it) }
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
     * The value for [key], which [compute] computes once per scan, such as an index of the production files that the
     * detectors read for every test file. A full scan thus stays linear in the size of the repository.
     */
    @Suppress("UNCHECKED_CAST")
    fun <T : Any> shared(
        key: String,
        compute: () -> T
    ): T = values.getOrPut(key, compute) as T

    private val values = mutableMapOf<String, Any>()
}

/**
 * The queries of the profiles that apply to [file] and of `[tests.queries]` in the configuration, which
 * `fragile-test` reads to find checks that a text is absent. The configured queries apply to every test file.
 */
fun ScanContext.searches(file: SourceFile): Profile.Queries =
    testProfiles(file).fold(shared(QuerySettings.TABLE) { QuerySettings.of(config) }) { all, profile ->
        all + profile.searches
    }

/** The source files of one scan, each lexed once for its path and language from the text that [read] gives. */
class SourceFiles(
    private val read: (String) -> String?
) {
    private val files = mutableMapOf<Pair<String, String>, SourceFile>()

    /** The source file that the scan holds for [path] in [language], lexed from [text] on the first call for them. */
    fun of(
        path: String,
        language: LanguageAdapter,
        text: String
    ): SourceFile = files.getOrPut(path to language.id) { SourceFile(path, language, text) }

    /** The source file of [path] in [language], or null when [read] gives no text. */
    fun of(
        path: String,
        language: LanguageAdapter
    ): SourceFile? = files[path to language.id] ?: read(path)?.let { of(path, language, it) }
}

/**
 * The queries of every profile of [language] and of `[tests.queries]`. They include profiles that do not apply to a
 * file, such as the Testing Library queries in a `node:test` test.
 */
fun ScanContext.searchesOf(language: String): Profile.Queries =
    shared("searches:$language") {
        profiles.filter { it.language == language }.fold(QuerySettings.of(config)) { all, profile ->
            all + profile.searches
        }
    }

/** The test double expectations of the profiles that apply to [file]. Their texts are not test inputs. */
fun ScanContext.doubles(file: SourceFile): Profile.Doubles =
    testProfiles(file).fold(Profile.Doubles.NONE) { all, profile -> all + profile.doubles }

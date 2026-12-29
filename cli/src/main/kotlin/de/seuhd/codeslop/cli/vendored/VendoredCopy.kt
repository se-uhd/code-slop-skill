package de.seuhd.codeslop.cli.vendored

import de.seuhd.codeslop.cli.catalog.Resources
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.Issue
import de.seuhd.codeslop.cli.check.row
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.ConfigException
import de.seuhd.codeslop.cli.util.Git
import de.seuhd.codeslop.cli.util.GitTree
import de.seuhd.codeslop.cli.util.RepositoryPaths
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import kotlin.io.path.invariantSeparatorsPathString

/**
 * The vendored copy of code-slop [version] in the repository at [root], for the contributors who install no plugin
 * (ADR 001): the plugin in the jar without its skills in `[install] plugin-dir`, and each skill of `[install] skills`
 * in each folder of `[install] skills-dir`. [write] writes the [files] and deletes each other file in the
 * [directories], unless HEAD lacks the content of such a file, and [check] reports each difference without a write.
 * Without the [wrapper] of an earlier copy, both refuse a `plugin-dir` with other files in these directories.
 */
class VendoredCopy(
    private val root: Path,
    config: Config,
    private val plugin: Resources = Resources.bundled(),
    private val version: String
) {
    private val table = config.table(TABLE)
    private val pluginDir = table.string("plugin-dir")
    private val skillsDirs = table.strings("skills-dir").orEmpty().distinct()
    private val folders by lazy {
        skillsDirs.distinctBy { dir ->
            try {
                root.resolve(dir).toRealPath().toString()
            } catch (_: IOException) {
                dir
            }
        }
    }
    private val configured = table.strings("skills")
    private val bundled by lazy {
        plugin
            .list("skills")
            .keys
            .map { it.substringBefore('/') }
            .toSet()
    }
    private val skills by lazy { (configured ?: DEFAULT_SKILLS).filter { it in bundled } }
    private val attributes = "$pluginDir/.gitattributes"

    /** The path of the wrapper script of the copy. A file at this path means that an earlier install wrote the copy. */
    val wrapper = "$pluginDir/hooks/run-code-slop.sh"

    /** The rows of the problems of `[install]`: each `unsafe-path`, then each `invalid-setting`. */
    val problems: List<String> by lazy {
        val paths = listOfNotNull(pluginDir?.let { "plugin-dir" to it }) + skillsDirs.map { "skills-dir" to it }
        val unsafe =
            paths.mapNotNull { [key, path] ->
                RepositoryPaths.problem(path)?.let { row(UNSAFE_PATH, "[install] $key = \"$path\" $it.") }
            }
        val settings =
            buildList {
                if (pluginDir == null) add(MISSING_PLUGIN_DIR)
                if (skillsDirs.isEmpty() && skills.isNotEmpty()) add(MISSING_SKILLS_DIR)
                configured.orEmpty().filterNot { it in bundled }.forEach {
                    add("[install] skills names \"$it\", which code-slop $version does not have.")
                }
                for (skill in skills) {
                    READS[skill].orEmpty().filter { it in bundled && it !in skills }.forEach {
                        add("[install] skills names \"$skill\", which reads the files of \"$it\". Add \"$it\".")
                    }
                }
            }
        unsafe + settings.map { row(INVALID_SETTING, it) }
    }

    /**
     * The directories of the copy: the parts of the plugin in `plugin-dir`, and each skill of `[install] skills` in
     * each skills folder. Of two skills folders that lead to the same directory, the first counts.
     */
    val directories: List<String> by lazy {
        PARTS.map { "$pluginDir/$it" } + folders.flatMap { dir -> skills.map { "$dir/$it" } }
    }

    /** Whether [path] is a vendored copy (GLOSSARY): a path that [write] writes or deletes, whatever its bytes. */
    fun isCopy(path: String): Boolean = path == attributes || directories.any { path.startsWith("$it/") }

    /**
     * The files of the copy by their paths relative to the root. A skill copy names the folder `plugin-dir` by its path
     * from the skill copy, in place of `<skill-dir>/../../`, the root of the plugin.
     */
    fun files(): Map<String, String> =
        buildMap {
            for (part in PARTS) plugin.list(part).forEach { [path, text] -> put("$pluginDir/$part/$path", text) }
            put(attributes, ATTRIBUTES)
            for (dir in folders) {
                for (skill in skills) {
                    val up = Path.of("$dir/$skill").relativize(Path.of("$pluginDir")).invariantSeparatorsPathString
                    plugin.list("skills/$skill").forEach { [path, text] ->
                        put("$dir/$skill/$path", text.replace(PLUGIN_ROOT, "$SKILL_DIR$up/"))
                    }
                }
            }
        }.toSortedMap()

    /**
     * Writes each file that differs, deletes the other files in [directories], and notes them and the ignored files. It
     * first resolves every path. Without [force], it changes nothing when HEAD lacks the content of a file that it
     * would overwrite or delete.
     */
    fun write(force: Boolean = false): CheckResult {
        refusals().takeIf { it.isNotEmpty() }?.let { return CheckResult(failures = it) }
        val files = files()
        val deleted = list(directories).filter { it !in files }.associateWith(::file)
        val written = files.filter { [path, text] -> difference(path, text) != null }
        val overwritten = written.mapKeys { file(it.key) }.filter { [file, text] -> differs(file, text) }.keys
        val changed = deleted.values + overwritten.map { it.toRealPath() }
        val uncommitted = if (force) emptyList() else uncommitted(root, changed)
        return if (uncommitted.isEmpty()) {
            deleted.values.forEach(::delete)
            written.forEach { [path, text] ->
                RepositoryPaths.write(file(path), text, EXECUTABLE.takeIf { isScript(path) })
            }
            CheckResult(
                notes =
                    listOf(
                        deleted.keys.map { row(DELETED_FILE, "is not part of code-slop $version.", it) },
                        written.keys.map { row(WRITTEN_FILE, "is a copy of code-slop $version.", it) },
                        ignored(files.keys)
                    ).flatten()
            )
        } else {
            CheckResult(failures = uncommitted)
        }
    }

    /**
     * Reports each file of the copy that is missing, differs, or is not executable, and each other file in a directory
     * of the copy.
     */
    fun check(): CheckResult {
        refusals().takeIf { it.isNotEmpty() }?.let { return CheckResult(failures = it) }
        val files = files()
        val differing =
            files.mapNotNull { [path, text] ->
                difference(path, text)?.let { Issue(path, null, "$it $RUN", kind = DIFFERING_COPY) }
            }
        val extra = list(directories).filter { it !in files }
        return CheckResult(issues = differing + extra.map { Issue(it, null, EXTRA, kind = EXTRA_FILE) })
    }

    private fun file(path: String): Path = RepositoryPaths.resolve(root, path, "the vendored path")

    private fun isScript(path: String): Boolean = path.endsWith(".sh") || path.startsWith("$pluginDir/hooks/")

    private fun difference(
        path: String,
        text: String
    ): String? {
        val file = file(path)
        return when {
            !Files.isRegularFile(file) -> "is missing."
            differs(file, text) -> "differs from code-slop $version."
            isScript(path) && !Files.isExecutable(file) -> "is not executable."
            else -> null
        }
    }

    private fun refusals(): List<String> {
        if (problems.isNotEmpty() || Files.isRegularFile(file(wrapper))) return problems
        val files = files()
        val paths = list(PARTS.map { "$pluginDir/$it" }) + listOf(attributes).filter { Files.exists(file(it)) }
        return paths
            .filter { path -> files[path]?.toByteArray()?.contentEquals(Files.readAllBytes(file(path))) != true }
            .map {
                row(
                    FOREIGN_FILE,
                    "is in a directory of the vendored copy, and $wrapper of an earlier copy is missing. $OWN_FOLDER " +
                        "Name such a folder, or move the file.",
                    it
                )
            }
    }

    private fun list(dirs: List<String>): List<String> =
        dirs.flatMap { dir ->
            val start = file(dir).takeIf { Files.isDirectory(it) }?.toRealPath()
            if (start == null) {
                emptyList()
            } else {
                Files.walk(start).use { paths ->
                    paths
                        .filter { !Files.isDirectory(it, LinkOption.NOFOLLOW_LINKS) }
                        .map { "$dir/${start.relativize(it).invariantSeparatorsPathString}" }
                        .toList()
                        .sorted()
                }
            }
        }

    private fun delete(file: Path) {
        Files.delete(file)
        val top = root.toRealPath()
        var dir = file.parent
        while (dir != top && !Files.isSymbolicLink(dir) && Files.list(dir).use { !it.findAny().isPresent }) {
            Files.delete(dir)
            dir = dir.parent
        }
    }

    private fun ignored(paths: Collection<String>): List<String> =
        Git
            .ignoreRules(root, paths)
            .entries
            .groupBy({ it.value }, { it.key })
            .map { [rule, files] ->
                val more =
                    when (val others = files.size - 1) {
                        0 -> ""
                        1 -> ", as is 1 more file of the copy"
                        else -> ", as are $others more files of the copy"
                    }
                row(IGNORED_COPY, "is ignored by Git through $rule$more. $IGNORED", files.min())
            }

    companion object {
        private const val TABLE = "install"
        private val PARTS = listOf("hooks", "rules", "profiles", "mutation", "vale")
        private val DEFAULT_SKILLS = listOf("review-tests", "review-tests-diff")
        private const val SKILL_DIR = "<skill-dir>/"
        private const val PLUGIN_ROOT = "$SKILL_DIR../../"
        private const val EXECUTABLE = "rwxr-xr-x"
        private const val ATTRIBUTES =
            "# Written by code-slop install-vendored-copy: sh runs these scripts only with LF line endings.\n" +
                "*.sh text eol=lf\nhooks/** text eol=lf\n"
        private const val UNSAFE_PATH = "unsafe-path"
        private const val INVALID_SETTING = "invalid-setting"
        private const val WRITTEN_FILE = "written-file"
        private const val DELETED_FILE = "deleted-file"
        private const val IGNORED_COPY = "ignored-copy"
        private const val DIFFERING_COPY = "differing-copy"
        private const val EXTRA_FILE = "extra-file"
        private const val FOREIGN_FILE = "foreign-file"
        private const val UNCOMMITTED_FILE = "uncommitted-file"
        private const val RUN = "Run code-slop install-vendored-copy."
        private const val OWN_FOLDER =
            "[install] plugin-dir must name a folder of its own, such as \".claude/code-slop\", because " +
                "install-vendored-copy replaces its .gitattributes and replaces or deletes each file in its hooks/, " +
                "rules/, profiles/, mutation/, and vale/ that is not a copy."
        private const val EXTRA =
            "is in a directory of the vendored copy and not part of it. Move it elsewhere, or commit it and run " +
                "code-slop install-vendored-copy, which deletes it."
        private const val UNCOMMITTED =
            "has content that HEAD does not hold, and install-vendored-copy would overwrite or delete the file. " +
                "Commit the file, move it out of the vendored copy, or call install-vendored-copy with --force."
        private const val IGNORED =
            "A clone lacks such a file, so check-vendored-copy fails there. Change the rule, or add the files with " +
                "git add --force."
        private const val MISSING_PLUGIN_DIR = "[install] plugin-dir is missing. $OWN_FOLDER"
        private const val MISSING_SKILLS_DIR =
            "[install] skills-dir is missing. Name the list of folders from which the agentic coding tools of the " +
                "repository read skills, or set [install] skills = []."

        private fun differs(
            file: Path,
            text: String
        ): Boolean = Files.isRegularFile(file) && !Files.readAllBytes(file).contentEquals(text.toByteArray())

        private fun uncommitted(
            root: Path,
            changed: List<Path>
        ): List<String> {
            val paths = changed.map { RepositoryPaths.relative(root, it) }.toSortedSet()
            return (paths - GitTree(root, "HEAD").held(paths)).map { row(UNCOMMITTED_FILE, UNCOMMITTED, it) }
        }

        /** The skills whose files each skill reads when it runs, so that the copy holds them only together. */
        val READS =
            mapOf(
                "review-tests-diff" to listOf("review-tests"),
                "review-comments-diff" to listOf("review-comments"),
                "review-diff" to listOf("review-repo"),
                "review-rework" to listOf("review-diff", "review-repo")
            )

        /**
         * The copy of [version] for the configuration [config] of [root], or null when [config] has a problem, such
         * as a value of the wrong type. Then no file counts as a copy, and a scan reads every file.
         */
        fun of(
            root: Path,
            config: Config,
            version: String,
            plugin: Resources = Resources.bundled()
        ): VendoredCopy? =
            try {
                VendoredCopy(root, config, plugin, version).takeIf { it.problems.isEmpty() }
            } catch (_: ConfigException) {
                null
            }
    }
}

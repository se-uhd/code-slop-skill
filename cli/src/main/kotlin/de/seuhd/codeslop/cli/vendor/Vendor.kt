package de.seuhd.codeslop.cli.vendor

import de.seuhd.codeslop.cli.catalog.Resources
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.ConfigException
import de.seuhd.codeslop.cli.config.GitHooksPath
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.review.ReviewConfig
import de.seuhd.codeslop.cli.tests.TestFiles
import de.seuhd.codeslop.cli.util.Git
import de.seuhd.codeslop.cli.util.RepositoryPaths
import de.seuhd.codeslop.cli.vendored.Copies
import de.seuhd.codeslop.cli.vendored.Layout
import de.seuhd.codeslop.cli.vendored.Manifest
import de.seuhd.codeslop.cli.vendored.VendoredTexts
import java.nio.file.Path

/**
 * Copies the skills of the plugin, one shared copy of the catalogs that they read, the hook launcher, and the pi
 * extension into a repository that does not install the plugin. A manifest records the SHA-256 of each copy. [check]
 * fails when a copy was edited, deleted, renamed, or added, or differs from this version. It also fails when the
 * running jar is not the one that `mise.toml` pins ([JarPin]), and when Git ignores a copy. With
 * `[review] required = true`, `vendor` also writes the `pre-push` hook ([PushHook]). [write] and [check] read and write
 * only the paths below the root that [Layout] manages, and never through a symbolic link.
 */
class Vendor(
    root: Path,
    private val config: Config,
    private val plugin: Resources = Resources.bundled(),
    private val version: String,
    private val force: Boolean = false,
    private val jarPin: JarPin = JarPin(root)
) {
    private val root: Path = root.toRealPath()
    private val required = config.bool(ReviewConfig.REQUIRED) == true
    private val texts = VendoredTexts(this.root, config, plugin, version)
    private val layout = texts.layout
    private val contents = texts.contents
    private val copies = texts.copies
    private val testFiles = TestFiles(this.root, config)
    private val pushHook = PushHook(copies, layout)
    private val registrations =
        layout.launcher?.let { Registrations(this.root, plugin, it, layout.registrations, config) }
    private val hookDir = GitHooksPath.of(config).trimEnd('/').takeIf { RepositoryPaths.problem(it) == null }

    /**
     * The files that this version writes, by path relative to the root. Next to a `pre-push` hook of the repository,
     * the code-slop hook is `code-slop-pre-push`, which the repository hook calls. Without `[review] required`, it is a
     * stub that exits 0, written only while the repository hook names it ([PushHook.namesCopy]).
     */
    fun files(): Map<String, String> = withOwnHook(contents.files(languages()))

    private fun languages(): List<String> =
        layout.languages ?: testLanguages()?.ifEmpty { null } ?: Languages.all.map { it.id }

    private fun testLanguages(): List<String>? =
        Git
            .paths(root, "ls-files", "-z")
            ?.mapNotNull { testFiles.languageOf(it)?.id }
            ?.distinct()

    private fun withOwnHook(files: Map<String, String>): Map<String, String> {
        val dir = hookDir ?: return files
        val hook = "$dir/${Layout.PRE_PUSH}"
        val manifest = Manifest.read(root, layout.manifest, layout::manages)
        val written = files[hook]?.let(Copies::sha256)
        val own = copies.isFile(hook) && hook !in manifest.hashes && copies.hash(hook) != written
        val called =
            when {
                !own -> null
                required -> files[hook]
                PushHook.namesCopy(copies.text(hook)) -> plugin.read(PUSH_STUB)
                else -> null
            }
        return called?.let { (files - hook + ("$dir/${Layout.CALLED_PRE_PUSH}" to it)).toSortedMap() } ?: files
    }

    /**
     * Writes the files and the manifest, deletes the files of the previous manifest that this version drops, and notes
     * each file that it writes or deletes and each violation of [PushHook] or [Registrations]. It refuses to replace an
     * edited copy or, without `force`, a foreign file. A copy with the text of this version is no edit.
     */
    fun write(): CheckResult {
        if (layout.problems.isNotEmpty()) return CheckResult(failures = layout.problems)
        val manifest = Manifest.read(root, layout.manifest, layout::manages)
        val files = files()
        val refusals = refusals(manifest, files)
        return if (refusals.isEmpty()) {
            val written = replace(manifest, files)
            val violations = pushHook.violations(files) + registrations?.violations().orEmpty()
            written + CheckResult(notes = violations.map(Violation::toString))
        } else {
            CheckResult(violations = refusals)
        }
    }

    /**
     * Compares the copies and their directories with the manifest, and the manifest with this version. It also reports
     * each launcher event that `.claude/settings.json` or `.codex/hooks.json` does not register, because `vendor` does
     * not rewrite these files.
     */
    fun check(): CheckResult {
        if (layout.problems.isNotEmpty()) return CheckResult(failures = layout.problems)
        val manifest = Manifest.read(root, layout.manifest, layout::manages)
        val expected = withOwnHook(contents.files(layout.languages ?: manifest.languages ?: languages()))
        val links =
            links(
                buildSet {
                    addAll(expected.keys)
                    addAll(manifest.hashes.keys)
                    addAll(layout.directories)
                }
            )
        val clear = { path: String -> links.firstOrNull { path == it.path || path.startsWith("${it.path}/") } == null }
        val added = added(manifest, clear).associateWith { if (copies.isFile(it)) copies.hash(it) else null }
        val findings = Findings(layout, copies, manifest, version)
        val ignored =
            ignored(expected.keys + layout.manifest).map { (rule, paths) ->
                Violation(paths.first(), null, "is ignored by Git through $rule${more(paths)}. $IGNORED")
            }
        val violations =
            buildList {
                addAll(manifest.problems)
                addAll(links)
                addAll(findings.version())
                addAll(findings.copies(added, clear))
                addAll(findings.outdated(expected))
                addAll(added.keys.map { Violation(it, null, ADDED) })
                addAll(findings.languages(contents.relevant(), testLanguages().orEmpty()))
                addAll(ignored)
            }
        return CheckResult(
            violations =
                buildList {
                    addAll(violations.distinctBy { it.path to it.line })
                    addAll(jarPin.violations(version))
                    addAll(pushHook.violations(expected))
                    addAll(registrations?.violations().orEmpty())
                }
        )
    }

    private fun replace(
        manifest: Manifest,
        files: Map<String, String>
    ): CheckResult {
        val deleted = (manifest.hashes.keys - files.keys).filter(copies::isFile)
        deleted.forEach(copies::delete)
        val written = files.filterNot { (path, text) -> copies.isCurrent(path, text) }
        written.forEach { (path, text) -> copies.write(path, text) }
        val hashes = files.mapValues { Copies.sha256(it.value) }
        copies.write(layout.manifest, Manifest.render(version, languages(), hashes))
        val ignored =
            ignored(files.keys + layout.manifest).map { (rule, paths) ->
                "Git ignores ${paths.first()} through $rule${more(paths)}. $IGNORED"
            }
        return CheckResult(
            notes =
                buildList {
                    addAll(deleted.map { "Deleted $it." })
                    addAll(written.keys.map { "Wrote $it." })
                    add("Wrote ${layout.manifest} with the hashes of the ${files.size} files of code-slop $version.")
                    addAll(ignored)
                }
        )
    }

    private fun ignored(paths: Collection<String>): Map<String, List<String>> =
        Git
            .ignoreRules(root, paths)
            .entries
            .groupBy({ it.value }, { it.key })
            .mapValues { it.value.sorted() }

    private fun refusals(
        manifest: Manifest,
        files: Map<String, String>
    ): List<Violation> {
        val links =
            links(
                buildSet {
                    addAll(files.keys)
                    addAll(manifest.hashes.keys)
                    addAll(layout.directories)
                    add(layout.manifest)
                }
            )
        if (manifest.problems.isNotEmpty() || links.isNotEmpty()) return manifest.problems + links
        val edited =
            manifest.hashes.filter { (path, hash) ->
                val current = files[path]?.let(Copies::sha256)
                copies.exists(path) && !(copies.isFile(path) && copies.hash(path).let { it == hash || it == current })
            }
        val foreign =
            files.filter { (path, text) ->
                !force && path !in manifest.hashes && copies.exists(path) &&
                    !(copies.isFile(path) && copies.hash(path) == Copies.sha256(text))
            }
        val added = added(manifest) { true }.filterNot { it in files }
        return buildList {
            addAll(edited.keys.map { Violation(it, null, EDITED) })
            addAll(foreign.keys.map { Violation(it, null, FOREIGN) })
            addAll(added.map { Violation(it, null, ADDED) })
        }
    }

    private fun links(paths: Collection<String>): List<Violation> =
        paths.mapNotNull { RepositoryPaths.link(root, it) }.distinct().map(Manifest::linked)

    private fun added(
        manifest: Manifest,
        clear: (String) -> Boolean
    ): List<String> =
        layout.directories
            .filter(clear)
            .flatMap(copies::list)
            .filter { it !in manifest.hashes && it != layout.manifest }

    companion object {
        /**
         * The [Vendor] of [version] for the configuration [config] of [root], or null when `vendor` refuses [config],
         * such as for a value of the wrong type or a problem with the layout ([VendoredTexts.of]).
         */
        fun of(
            root: Path,
            config: Config,
            version: String
        ): Vendor? =
            try {
                Vendor(root, config, version = version).takeIf { it.layout.problems.isEmpty() }
            } catch (_: ConfigException) {
                null
            }

        private fun more(paths: List<String>): String =
            when (val others = paths.size - 1) {
                0 -> ""
                1 -> ", as is 1 more file that code-slop vendor writes"
                else -> ", as are $others more files that code-slop vendor writes"
            }

        internal const val RUN = "Run code-slop vendor."
        private const val PUSH_STUB = "hooks/pre-push-stub"
        internal const val EDITED = "was edited after code-slop vendor wrote it. Restore it, or change it in code-slop."
        private const val FOREIGN =
            "exists, and code-slop vendor did not write it. Move it away, or replace it with code-slop vendor --force."
        private const val IGNORED =
            "A commit leaves such a file out, so vendor --check fails in a clone. Change the rule, or add the files " +
                "with git add --force."
        private const val ADDED =
            "was added to a directory that code-slop vendor writes, and the skills read it. Remove it, or add it to " +
                "code-slop."
    }
}

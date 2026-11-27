package de.seuhd.codeslop.cli.vendor

import de.seuhd.codeslop.cli.catalog.Resources
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.tests.TestFiles
import de.seuhd.codeslop.cli.util.Git
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermission
import java.security.MessageDigest

/**
 * Copies the skills, one shared copy of the catalogs they read, the hook launcher, and the pi extension of the plugin
 * into a repository that does not install the plugin, and records the SHA-256 of each copy in a manifest. [check] fails
 * when a copy was edited or differs from what this version of code-slop writes.
 */
class Vendor(
    private val root: Path,
    config: Config,
    private val plugin: Resources = Resources.bundled(),
    private val version: String
) {
    private val vendor = config.table("vendor")
    private val manifestPath = vendor.string("manifest") ?: "$DATA_DIR/vendor.tsv"
    private val testFiles = TestFiles(config)

    /** The files that this version writes, by their path relative to the root. */
    fun files(): Map<String, String> {
        val files = sortedMapOf<String, String>()
        vendor.string("launcher").orDefault(".claude/hooks/code-slop-hook.sh")?.let {
            files[it] = plugin.read("hooks/code-slop-hook.sh")
            // ADR-001 sh fails on CRLF with exit code 2, which Codex reads as a block, and core.autocrlf writes CRLF
            if (it.contains('/')) files["${it.substringBeforeLast('/')}/.gitattributes"] = lineEndings(it)
        }
        vendor.string("pi-extension").orDefault(".pi/extensions/code-slop.ts")?.let {
            files[it] = plugin.read("hooks/pi-extension.ts")
        }
        val skillsDir = vendor.string("skills-dir") ?: ".claude/skills"
        for (skill in vendor.strings("skills") ?: DEFAULT_SKILLS) {
            plugin.list("skills/$skill").forEach { (path, text) -> files["$skillsDir/$skill/$path"] = text }
        }
        catalogFiles().forEach { (path, text) -> files["$DATA_DIR/catalog/$path"] = text }
        return files
    }

    /** Writes the files and the manifest, and deletes the files of the previous manifest that this version drops. */
    fun write(): CheckResult {
        val edited = check().violations.filter { it.message == EDITED }
        if (edited.isNotEmpty()) return CheckResult(violations = edited)
        val files = files()
        (readManifest().keys - files.keys).forEach { delete(root.resolve(it)) }
        files.forEach { (path, text) ->
            val file = root.resolve(path)
            Files.createDirectories(file.parent)
            Files.writeString(file, text)
            if (path.endsWith(".sh")) Files.setPosixFilePermissions(file, EXECUTABLE)
        }
        val lines = files.map { (path, text) -> "${sha256(text)}\t$path" }
        Files.writeString(root.resolve(manifestPath), (listOf(header()) + lines).joinToString("\n", postfix = "\n"))
        return CheckResult(notes = listOf("Wrote ${files.size} files and $manifestPath."))
    }

    /** Compares the copies with the manifest and with the files of this version. */
    fun check(): CheckResult {
        val manifest = readManifest()
        val expected = files()
        val violations = mutableListOf<Violation>()
        for ((path, hash) in manifest) {
            val file = root.resolve(path)
            val actual = if (Files.isRegularFile(file)) sha256(Files.readString(file)) else null
            if (actual != hash) violations += Violation(path, null, EDITED)
        }
        for ((path, text) in expected) {
            if (manifest[path] !=
                sha256(text)
            ) {
                violations += Violation(path, null, "differs from code-slop $version. $RUN")
            }
        }
        (manifest.keys - expected.keys).forEach {
            violations +=
                Violation(it, null, "is no longer part of code-slop. $RUN")
        }
        return CheckResult(violations = violations.distinctBy { it.path })
    }

    private fun delete(file: Path) {
        Files.deleteIfExists(file)
        var dir = file.parent
        while (dir != root && dir.startsWith(root) && isEmpty(dir)) {
            Files.delete(dir)
            dir = dir.parent
        }
    }

    private fun isEmpty(dir: Path): Boolean = Files.isDirectory(dir) && Files.list(dir).use { !it.findAny().isPresent }

    private fun catalogFiles(): Map<String, String> {
        val languages =
            vendor.strings("languages")
                ?: (
                    Git.trackedFiles(root).mapNotNull { testFiles.languageOf(it)?.id }.distinct().ifEmpty {
                        Languages.all.map { it.id }
                    }
                )
        val profiles = plugin.list("profiles").filterKeys { path -> languages.any { path.startsWith("$it/") } }
        val parts = vendor.strings("catalog") ?: listOf("rules", "profiles", "mutation")
        return listOf("rules" to plugin.list("rules"), "profiles" to profiles, "mutation" to plugin.list("mutation"))
            .filter { (part, _) -> part in parts }
            .flatMap { (part, files) -> files.map { (path, text) -> "$part/$path" to text } }
            .toMap()
    }

    private fun readManifest(): Map<String, String> {
        val file = root.resolve(manifestPath)
        if (!Files.isRegularFile(file)) return emptyMap()
        return Files
            .readAllLines(file)
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .associate { it.substringAfter('\t') to it.substringBefore('\t') }
    }

    private fun header() =
        "# Files that code-slop $version copied (code-slop vendor). Do not edit them: code-slop vendor --check fails."

    private fun lineEndings(launcher: String): String =
        "# Written by code-slop vendor: sh runs the launcher only with LF line endings.\n" +
            "${launcher.substringAfterLast('/')} text eol=lf\n"

    private fun String?.orDefault(default: String): String? =
        when (this) {
            null -> default
            "" -> null
            else -> this
        }

    private fun sha256(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { HEX.format(it) }

    companion object {
        /**
         * The directory of the shared copy of the catalogs, the manifest, and the configuration of a repository. A
         * vendored skill reads the catalogs from `<skill-dir>/../../code-slop/catalog/`.
         */
        const val DATA_DIR = ".claude/code-slop"
        private val DEFAULT_SKILLS = listOf("review-tests", "review-tests-diff")
        private const val EDITED = "was edited after code-slop vendor wrote it. Restore it, or change it in code-slop."
        private const val RUN = "Run code-slop vendor."
        private const val HEX = "%02x"
        private val EXECUTABLE =
            setOf(
                PosixFilePermission.OWNER_READ,
                PosixFilePermission.OWNER_WRITE,
                PosixFilePermission.OWNER_EXECUTE,
                PosixFilePermission.GROUP_READ,
                PosixFilePermission.GROUP_EXECUTE,
                PosixFilePermission.OTHERS_READ,
                PosixFilePermission.OTHERS_EXECUTE
            )
    }
}

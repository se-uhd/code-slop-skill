package de.seuhd.codeslop.cli.vendor

import de.seuhd.codeslop.cli.catalog.Resources
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.mutation.MutationAdapters
import de.seuhd.codeslop.cli.tests.TestFiles
import de.seuhd.codeslop.cli.util.Git
import java.nio.file.Path

internal class Contents(
    private val root: Path,
    private val plugin: Resources,
    private val layout: Layout,
    private val testFiles: TestFiles
) {
    fun files(languages: List<String>): Map<String, String> {
        val files = sortedMapOf<String, String>()
        layout.launcher?.let { files[it] = plugin.read("hooks/code-slop-hook.sh") }
        layout.runner?.let { files[it] = plugin.read("hooks/code-slop.sh") }
        // ADR-001 sh fails on CRLF with exit code 2, which Codex reads as a block, and core.autocrlf writes CRLF
        layout.lineEndings.forEach { (path, scripts) -> files[path] = lineEndings(scripts) }
        layout.piExtension?.let { files[it] = layout.withLauncher(plugin.read("hooks/pi-extension.ts")) }
        layout.prePush?.let { files[it] = layout.withRunner(plugin.read("hooks/${Layout.PRE_PUSH}")) }
        for (dir in layout.skillsDirs) {
            for (skill in layout.skills) {
                plugin.list("skills/$skill").forEach { (path, text) ->
                    files["$dir/$skill/$path"] = layout.skillText(dir, skill, path, text)
                }
            }
        }
        catalog(languages).forEach { (path, text) -> files["${Layout.CATALOG}/$path"] = text }
        return files
    }

    fun languages(): List<String> = layout.languages ?: testLanguages()?.ifEmpty { null } ?: Languages.all.map { it.id }

    fun testLanguages(): List<String>? =
        Git
            .paths(root, "ls-files", "-z")
            ?.mapNotNull { testFiles.languageOf(it)?.id }
            ?.distinct()

    fun relevant(): Set<String> =
        plugin
            .list(Layout.PROFILES)
            .keys
            .map { it.substringBefore('/') }
            .toSet() +
            MutationAdapters.all.flatMap { it.languages }

    private fun lineEndings(scripts: List<String>): String =
        "# Written by code-slop vendor: sh runs these scripts only with LF line endings.\n" +
            scripts.joinToString("") { "$it text eol=lf\n" }

    private fun catalog(languages: List<String>): Map<String, String> {
        val profiles = plugin.list(Layout.PROFILES).filterKeys { path -> languages.any { path.startsWith("$it/") } }
        val tools =
            MutationAdapters.all
                .filter { adapter ->
                    adapter.languages.any(languages::contains)
                }.map { it.tool }
        val mutation = plugin.list(Layout.MUTATION).filterKeys { path -> tools.any { path.startsWith("$it/") } }
        return listOf("rules" to plugin.list("rules"), Layout.PROFILES to profiles, Layout.MUTATION to mutation)
            .filter { (part, _) -> part in layout.parts }
            .flatMap { (part, files) -> files.map { (path, text) -> "$part/$path" to text } }
            .toMap()
    }
}

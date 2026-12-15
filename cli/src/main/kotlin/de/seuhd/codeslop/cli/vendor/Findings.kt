package de.seuhd.codeslop.cli.vendor

import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.vendored.Copies
import de.seuhd.codeslop.cli.vendored.Layout
import de.seuhd.codeslop.cli.vendored.Manifest

internal class Findings(
    private val layout: Layout,
    private val copies: Copies,
    private val manifest: Manifest,
    private val version: String
) {
    fun version(): List<Violation> =
        when {
            !manifest.exists -> {
                listOf(Violation(layout.manifest, null, "is missing. ${Vendor.RUN}"))
            }

            manifest.version != version -> {
                val written = manifest.version ?: "an unknown version"
                listOf(
                    Violation(layout.manifest, null, "comes from code-slop $written, not $version. ${Vendor.RUN}")
                )
            }

            else -> {
                emptyList()
            }
        }

    fun copies(
        added: Map<String, String?>,
        clear: (String) -> Boolean
    ): List<Violation> =
        manifest.hashes.filterKeys(clear).mapNotNull { (path, hash) ->
            val renamed = added.entries.firstOrNull { it.value == hash }?.key
            when {
                !copies.exists(path) && renamed != null -> {
                    Violation(path, null, "was renamed to $renamed. Rename it back.")
                }

                !copies.exists(path) -> {
                    Violation(path, null, "was deleted after code-slop vendor wrote it. ${Vendor.RUN}")
                }

                !copies.isFile(path) || copies.hash(path) != hash -> {
                    Violation(path, null, Vendor.EDITED)
                }

                Copies.isScript(path) && !copies.isExecutable(path) -> {
                    Violation(path, null, "is not executable, although code-slop vendor made it so. ${Vendor.RUN}")
                }

                else -> {
                    null
                }
            }
        }

    fun outdated(expected: Map<String, String>): List<Violation> =
        expected.filter { (path, text) -> manifest.hashes[path] != Copies.sha256(text) }.keys.map {
            Violation(it, null, "differs from code-slop $version. ${Vendor.RUN}")
        } +
            (manifest.hashes.keys - expected.keys).map {
                Violation(it, null, "is no longer part of code-slop $version. ${Vendor.RUN}")
            }

    fun languages(
        relevant: Set<String>,
        tested: List<String>
    ): List<Violation> {
        val recorded = manifest.languages
        val selects = Layout.PROFILES in layout.parts || Layout.MUTATION in layout.parts
        if (layout.languages != null || recorded == null || !selects) return emptyList()
        return tested.filter { it in relevant && it !in recorded }.map {
            Violation(
                Layout.CATALOG,
                null,
                "has no profiles or mutation tools for $it, a language of the test files in the repository. " +
                    Vendor.RUN
            )
        }
    }
}

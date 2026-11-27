package de.seuhd.codeslop.cli.vendor

import de.seuhd.codeslop.cli.check.Violation

/** The findings of `vendor --check` about the manifest, the copies that it lists, and this version of code-slop. */
internal class Findings(
    private val layout: Layout,
    private val copies: Copies,
    private val manifest: Manifest,
    private val version: String
) {
    /** A missing manifest, or one that another version of code-slop wrote. */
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

    /** Each copy that was deleted, renamed to one of [added], or edited, and each script without the executable bit. */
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

    /** The copies that differ from the files of this version, and those that this version no longer writes. */
    fun outdated(expected: Map<String, String>): List<Violation> =
        expected.filter { (path, text) -> manifest.hashes[path] != Copies.sha256(text) }.keys.map {
            Violation(it, null, "differs from code-slop $version. ${Vendor.RUN}")
        } +
            (manifest.hashes.keys - expected.keys).map {
                Violation(it, null, "is no longer part of code-slop $version. ${Vendor.RUN}")
            }

    /**
     * The languages of the test files that have profiles or a mutation tool in the plugin but not in the manifest, when
     * the configuration does not name the languages and the manifest does.
     */
    fun languages(contents: Contents): List<Violation> {
        val recorded = manifest.languages
        val selects = Layout.PROFILES in layout.parts || Layout.MUTATION in layout.parts
        if (layout.languages != null || recorded == null || !selects) return emptyList()
        val relevant = contents.relevant()
        return contents.testLanguages().orEmpty().filter { it in relevant && it !in recorded }.map {
            Violation(
                Layout.CATALOG,
                null,
                "has no profiles or mutation tools of $it, a language of the test files of the repository. " +
                    Vendor.RUN
            )
        }
    }
}

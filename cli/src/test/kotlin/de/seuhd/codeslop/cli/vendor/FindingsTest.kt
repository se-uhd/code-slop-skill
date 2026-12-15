package de.seuhd.codeslop.cli.vendor

import de.seuhd.codeslop.cli.catalog.Resources
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.vendored.Copies
import de.seuhd.codeslop.cli.vendored.Layout
import de.seuhd.codeslop.cli.vendored.Manifest
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class FindingsTest {
    @TempDir
    lateinit var root: Path

    private fun findings(
        manifest: Manifest,
        catalog: List<String> = listOf("rules", Layout.PROFILES, Layout.MUTATION)
    ) = Findings(
        Layout(Config(mapOf("catalog" to catalog)), Resources.bundled(), VERSION),
        Copies(root),
        manifest,
        VERSION
    )

    private fun manifest(version: String = VERSION) =
        Manifest(true, version, emptyMap(), emptyList(), languages = listOf("kotlin"))

    @Test
    fun `names the version that wrote the manifest, and nothing for a manifest of this version`() {
        val older = findings(manifest("2099-01")).version()

        assertThat(older.map { it.message }).singleElement().asString().contains("2099-01")
        assertThat(findings(manifest()).version()).isEmpty()
    }

    @Test
    fun `names the catalog for a new language of the tests only when it holds profiles or mutation tools`() {
        val catalogs = listOf(listOf("rules"), listOf("rules", Layout.PROFILES), listOf("rules", Layout.MUTATION))

        val paths =
            catalogs.map { catalog ->
                findings(manifest(), catalog).languages(setOf("go", "kotlin"), listOf("go", "kotlin")).map { it.path }
            }

        assertThat(paths).containsExactly(emptyList(), listOf(Layout.CATALOG), listOf(Layout.CATALOG))
    }

    private companion object {
        const val VERSION = "2099-02"
    }
}

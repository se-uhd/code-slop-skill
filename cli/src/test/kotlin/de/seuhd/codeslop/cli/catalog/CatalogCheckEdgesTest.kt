package de.seuhd.codeslop.cli.catalog

import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.mutation.MutationAdapter
import de.seuhd.codeslop.cli.mutation.MutationReport
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.Finding
import de.seuhd.codeslop.cli.tests.ScanContext
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

/** The cases of the catalog check with more than one detector, profile, language, or document. */
class CatalogCheckEdgesTest {
    @TempDir
    lateinit var plugin: Path

    private class Fake(
        override val rule: String,
        override val profile: String
    ) : Detector {
        override fun detect(
            file: SourceFile,
            context: ScanContext
        ): List<Finding> = emptyList()
    }

    private class Tool(
        override val tool: String
    ) : MutationAdapter {
        override val languages = setOf("kotlin")

        override fun parse(report: Path): MutationReport = MutationReport(tool, emptyList(), emptyList())
    }

    private fun write(
        path: String,
        text: String
    ) {
        Files.createDirectories(plugin.resolve(path).parent)
        Files.writeString(plugin.resolve(path), text)
    }

    private fun violations(
        detectors: List<Detector>,
        tools: List<MutationAdapter> = emptyList(),
        stale: String? = null
    ): List<String> {
        val resources = Resources(plugin)
        val rendered = CatalogDocs(Catalog.load(resources), Profile.load(resources), detectors, resources).render()
        val documents = rendered.mapValues { (path, text) -> if (path == stale) "$text\nold" else text }
        val check = CatalogCheck(resources, detectors, tools, Languages.all)
        return check.check(documents).violations.map { it.toString() }
    }

    private fun rule(
        id: String,
        detection: String = "deterministic"
    ) = "[[rule]]\nid = \"$id\"\ntitle = \"A rule\"\ndetection = \"$detection\"\n"

    private fun entry(id: String) = "[[rule]]\nid = \"$id\"\nbad = 'a'\ngood = 'b'\n"

    @Test
    fun `a detector of a known profile and a judgment rule without a detector pass beside the defects`() {
        write("rules/tests.toml", rule("N1") + rule("J1", "judgment") + rule("J2", "judgment") + rule("N1"))
        write("profiles/kotlin/junit5/profile.toml", entry("N1") + entry("J2"))
        write("profiles/kotlin/kotest/profile.toml", "markers = ['io.kotest']\n" + entry("N1"))
        val detectors =
            listOf(Fake("N1", "kotlin/junit5"), Fake("J2", "kotlin/junit5"), Fake("N1", "kotlin/kotest"))

        val violations = violations(detectors + Fake("N9", "kotlin/gone"))

        assertThat(violations.filter { "N1" in it || "J1" in it }).singleElement().asString().contains("N1")
        assertThat(violations).anyMatch { "J2" in it }.anyMatch { "kotlin/gone" in it }
        assertThat(violations.filter { "kotlin/junit5" in it || "kotlin/kotest" in it }).isEmpty()
    }

    @Test
    fun `a detector of every profile passes with the example of the only profile`() {
        write("rules/tests.toml", rule("N1"))
        write("profiles/kotlin/junit5/profile.toml", entry("N1"))

        assertThat(violations(listOf(Fake("N1", Detector.ANY)))).isEmpty()
    }

    @Test
    fun `a profile of a language without an adapter and a stale document are reported`() {
        write("rules/tests.toml", rule("N1", "judgment"))
        write("profiles/cobol/unit/profile.toml", "")
        write("profiles/kotlin/junit5/profile.toml", "")

        val violations = violations(emptyList(), stale = "docs/catalog/tests.md")

        assertThat(violations).anyMatch { it.startsWith("profiles/cobol/unit/profile.toml: ") && "cobol" in it }
        assertThat(violations).noneMatch { it.startsWith("profiles/kotlin/junit5/profile.toml: ") }
        assertThat(violations).anyMatch { it.startsWith("docs/catalog/tests.md: ") }
    }

    @Test
    fun `a mutation tool without its guide, a guide without its tool, and the name of a native tool are reported`() {
        write("rules/tests.toml", rule("N1", "judgment") + "principle = \"Run spotbugs.\"\n")
        write("profiles/kotlin/junit5/profile.toml", "[[native]]\ntool = \"spotbugs\"\n")
        write("mutation/pit/README.md", "# PIT\n")
        write("mutation/stryker/README.md", "# Stryker\n")

        val violations = violations(emptyList(), listOf(Tool("pit"), Tool("mull")))

        assertThat(violations).anyMatch { it.startsWith("mutation/mull/README.md: ") }
        assertThat(violations).anyMatch { it.startsWith("mutation/stryker/: ") }
        assertThat(violations).noneMatch { it.startsWith("mutation/pit") }
        assertThat(violations).anyMatch { it.startsWith("rules/tests.toml: N1: ") && "spotbugs" in it }
    }
}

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
        write(
            "rules/tests.toml",
            rule("runner-skips-test-form") + rule("judged-first", "judgment") + rule("judged-second", "judgment") +
                rule("runner-skips-test-form")
        )
        write("profiles/kotlin/junit5/profile.toml", entry("runner-skips-test-form") + entry("judged-second"))
        write("profiles/kotlin/kotest/profile.toml", "markers = ['io.kotest']\n" + entry("runner-skips-test-form"))
        val detectors =
            listOf(
                Fake("runner-skips-test-form", "kotlin/junit5"),
                Fake("judged-second", "kotlin/junit5"),
                Fake("runner-skips-test-form", "kotlin/kotest")
            )

        val violations = violations(detectors + Fake("broad-expected-failure", "kotlin/gone"))

        assertThat(
            violations.filter {
                "runner-skips-test-form" in it || "judged-first" in it
            }
        ).singleElement().asString().contains("runner-skips-test-form")
        assertThat(violations).anyMatch { "judged-second" in it }.anyMatch { "kotlin/gone" in it }
        assertThat(violations.filter { "kotlin/junit5" in it || "kotlin/kotest" in it }).isEmpty()
    }

    @Test
    fun `a detector of every profile passes with the example of the only profile`() {
        write("rules/tests.toml", rule("runner-skips-test-form"))
        write("profiles/kotlin/junit5/profile.toml", entry("runner-skips-test-form"))

        assertThat(violations(listOf(Fake("runner-skips-test-form", Detector.ANY)))).isEmpty()
    }

    @Test
    fun `a profile of a language without an adapter and a stale document are reported`() {
        write("rules/tests.toml", rule("runner-skips-test-form", "judgment"))
        write("profiles/cobol/unit/profile.toml", "")
        write("profiles/kotlin/junit5/profile.toml", "")

        val violations = violations(emptyList(), stale = "docs/catalog/tests.md")

        assertThat(violations).anyMatch { it.startsWith("profiles/cobol/unit/profile.toml: ") && "cobol" in it }
        assertThat(violations).noneMatch { it.startsWith("profiles/kotlin/junit5/profile.toml: ") }
        assertThat(violations).anyMatch { it.startsWith("docs/catalog/tests.md: ") }
    }

    @Test
    fun `a mutation tool without its guide, a guide without its tool, and the name of a native tool are reported`() {
        write("rules/tests.toml", rule("runner-skips-test-form", "judgment") + "principle = \"Run spotbugs.\"\n")
        write("profiles/kotlin/junit5/profile.toml", "[[native]]\ntool = \"spotbugs\"\n")
        write("mutation/pit/README.md", "# PIT\n")
        write("mutation/stryker/README.md", "# Stryker\n")

        val violations = violations(emptyList(), listOf(Tool("pit"), Tool("mull")))

        assertThat(violations).anyMatch { it.startsWith("mutation/mull/README.md: ") }
        assertThat(violations).anyMatch { it.startsWith("mutation/stryker/: ") }
        assertThat(violations).noneMatch { it.startsWith("mutation/pit") }
        assertThat(violations).anyMatch {
            it.startsWith("rules/tests.toml: runner-skips-test-form: ") &&
                "spotbugs" in it
        }
    }
}

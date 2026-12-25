package de.seuhd.codeslop.cli.catalog

import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.mutation.MutationAdapter
import de.seuhd.codeslop.cli.mutation.MutationReport
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.DetectorIssue
import de.seuhd.codeslop.cli.tests.ScanContext
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

/** Cases of the check of the rule sets that involve more than one detector, profile, language, or document. */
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
        ): List<DetectorIssue> = emptyList()
    }

    private class Tool(
        override val tool: String
    ) : MutationAdapter {
        override fun parse(report: Path): MutationReport = MutationReport(tool, emptyList(), emptyList())
    }

    private fun write(
        path: String,
        text: String
    ) {
        Files.createDirectories(plugin.resolve(path).parent)
        Files.writeString(plugin.resolve(path), text)
    }

    private fun issues(
        detectors: List<Detector>,
        tools: List<MutationAdapter> = emptyList(),
        stale: String? = null
    ): List<String> {
        val resources = Resources(plugin)
        val rendered = CatalogDocs(Catalog.load(resources), Profile.load(resources), detectors).render()
        val documents = rendered.mapValues { [path, text] -> if (path == stale) "$text\nold" else text }
        val check = CatalogCheck(resources, detectors, tools, Languages.all)
        return check.check(documents).issues.map { it.copy(kind = "").toString() }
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
            rule("neverfail-test") + rule("judged-first", "judgment") + rule("judged-second", "judgment") +
                rule("neverfail-test")
        )
        write("profiles/kotlin/junit5/profile.toml", entry("neverfail-test") + entry("judged-second"))
        write("profiles/kotlin/kotest/profile.toml", "markers = ['io.kotest']\n" + entry("neverfail-test"))
        val detectors =
            listOf(
                Fake("neverfail-test", "kotlin/junit5"),
                Fake("judged-second", "kotlin/junit5"),
                Fake("neverfail-test", "kotlin/kotest")
            )

        val issues = issues(detectors + Fake("neverfail-test", "kotlin/gone"))

        assertThat(
            issues.filter {
                "neverfail-test" in it || "judged-first" in it
            }
        ).singleElement().asString().contains("neverfail-test")
        assertThat(issues).anyMatch { "judged-second" in it }.anyMatch { "kotlin/gone" in it }
        assertThat(issues.filter { "kotlin/junit5" in it || "kotlin/kotest" in it }).isEmpty()
    }

    @Test
    fun `a detector of every profile passes with the example of the only profile`() {
        write("rules/tests.toml", rule("neverfail-test"))
        write("profiles/kotlin/junit5/profile.toml", entry("neverfail-test"))

        assertThat(issues(listOf(Fake("neverfail-test", Detector.ANY)))).isEmpty()
    }

    @Test
    fun `a profile of a language without an adapter and a stale document are reported`() {
        write("rules/tests.toml", rule("neverfail-test", "judgment"))
        write("profiles/cobol/unit/profile.toml", "")
        write("profiles/kotlin/junit5/profile.toml", "")

        val issues = issues(emptyList(), stale = CatalogDocs.PATH)

        assertThat(issues).anyMatch { it.startsWith("profiles/cobol/unit/profile.toml: ") && "cobol" in it }
        assertThat(issues).noneMatch { it.startsWith("profiles/kotlin/junit5/profile.toml: ") }
        assertThat(issues).anyMatch { it.startsWith("${CatalogDocs.PATH}: ") }
    }

    @Test
    fun `a mutation tool without its guide, a guide without its tool, and the name of a native tool are reported`() {
        write("rules/tests.toml", rule("neverfail-test", "judgment") + "principle = \"Run spotbugs.\"\n")
        write("profiles/kotlin/junit5/profile.toml", "[[native]]\ntool = \"spotbugs\"\n")
        write("mutation/pitest/README.md", "# PIT\n")
        write("mutation/stryker/README.md", "# Stryker\n")

        val issues = issues(emptyList(), listOf(Tool("pitest"), Tool("mull")))
        val resources = Resources(plugin)
        val documents = CatalogDocs(Catalog.load(resources), Profile.load(resources), emptyList()).render()
        val kinds =
            CatalogCheck(resources, emptyList(), listOf(Tool("pitest"), Tool("mull")), Languages.all)
                .check(documents)
                .issues
                .map { it.path to it.kind }

        assertThat(kinds).contains(
            "mutation/mull/README.md" to "adapter-without-readme",
            "mutation/stryker/" to "adapter-without-readme",
            "rules/tests.toml" to "name-of-a-language-or-tool"
        )
        assertThat(issues).anyMatch { it.startsWith("mutation/mull/README.md: ") }
        assertThat(issues).anyMatch { it.startsWith("mutation/stryker/: ") }
        assertThat(issues).noneMatch { it.startsWith("mutation/pitest") }
        assertThat(issues).anyMatch {
            it.startsWith("rules/tests.toml: neverfail-test: ") &&
                "spotbugs" in it
        }
    }
}

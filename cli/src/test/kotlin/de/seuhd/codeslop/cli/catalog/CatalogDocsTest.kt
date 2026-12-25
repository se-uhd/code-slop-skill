package de.seuhd.codeslop.cli.catalog

import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.support.MarkdownTable
import de.seuhd.codeslop.cli.support.valuesIn
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.DetectorIssue
import de.seuhd.codeslop.cli.tests.ScanContext
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class CatalogDocsTest {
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

    private fun write(
        path: String,
        text: String
    ) {
        Files.createDirectories(plugin.resolve(path).parent)
        Files.writeString(plugin.resolve(path), text)
    }

    private fun render(vararg detectors: Detector): Map<String, String> {
        val resources = Resources(plugin)
        return CatalogDocs(Catalog.load(resources), Profile.load(resources), detectors.toList()).render()
    }

    private fun row(
        document: String,
        id: String
    ): List<List<String>> = MarkdownTable.rows(document, id).single().map { it.split(", ") }

    private val rules =
        "[[category]]\nid = \"cannot-fail\"\ntitle = \"Cannot fail\"\n" +
            "[[rule]]\nid = \"asserts-only-own-setup\"\ncategory = \"cannot-fail\"\ntitle = \"First\"\n" +
            "detection = \"heuristic\"\n" +
            "baseline = true\n" +
            "principle = \"The principle.\"\n" +
            "[[rule]]\nid = \"production-logic-in-test\"\ncategory = \"cannot-fail\"\ntitle = \"Second\"\n" +
            "detection = \"deterministic\"\n" +
            "checked-by = [\"check-comments\"]\n"

    @Test
    fun `renders one document with a table per rule set and without the texts of the rules`() {
        write("rules/tests.toml", rules)
        write("rules/commits.toml", "[[rule]]\nid = \"C1\"\ntitle = \"Third\"\n")

        val documents = render()

        assertThat(documents.keys).containsExactly(CatalogDocs.PATH)
        val document = documents.getValue(CatalogDocs.PATH)
        assertThat(document).contains("## tests", "## commits").doesNotContain("The principle.", "cannot-fail")
        assertThat(MarkdownTable.rows(document, "C1")).containsExactly(listOf("C1", "Third", "unknown", ""))
    }

    @Test
    fun `lists the detection of each rule with its baseline, the profiles of its detectors, and its checks`() {
        write("rules/tests.toml", rules)
        val entries = "[[rule]]\nid = \"asserts-only-own-setup\"\n[[rule]]\nid = \"production-logic-in-test\"\n"
        write("profiles/kotlin/junit5/profile.toml", entries)
        write("profiles/go/testing/profile.toml", entries)

        val document =
            render(
                Fake("asserts-only-own-setup", "kotlin/junit5"),
                Fake("asserts-only-own-setup", "go/testing"),
                Fake("asserts-only-own-setup", "go/testing"),
                Fake("production-logic-in-test", "*")
            ).getValue(CatalogDocs.PATH)

        assertThat(row(document, "asserts-only-own-setup")).containsExactly(
            listOf("asserts-only-own-setup"),
            listOf("First"),
            listOf("heuristic", "baseline"),
            listOf("go/testing", "kotlin/junit5")
        )
        assertThat(row(document, "production-logic-in-test")).containsExactly(
            listOf("production-logic-in-test"),
            listOf("Second"),
            listOf("deterministic"),
            listOf("all languages", "`check-comments`")
        )
    }

    @Test
    fun `names each variation after its rule and leaves out a detector of a profile without an entry`() {
        write(
            "rules/tests.toml",
            "[[rule]]\nid = \"neverfail-test\"\ntitle = \"Rule\"\ndetection = \"judgment\"\n" +
                "[[rule.variation]]\ntitle = \"Weak\"\ndetection = \"deterministic\"\n"
        )
        write("profiles/go/testing/profile.toml", "")

        val document = render(Fake("neverfail-test", "go/testing")).getValue(CatalogDocs.PATH)

        val rows = MarkdownTable.rows(document, "neverfail-test")
        assertThat(rows.map { [_, title] -> valuesIn(title, "neverfail-test", "Rule", "Weak") })
            .containsExactly(listOf("Rule"), listOf("neverfail-test", "Weak"))
        assertThat(rows.map { it.drop(2) }).containsExactly(listOf("judgment", ""), listOf("deterministic", ""))
    }
}

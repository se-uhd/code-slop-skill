package de.seuhd.codeslop.cli.catalog

import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.Finding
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
        ): List<Finding> = emptyList()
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
        return CatalogDocs(Catalog.load(resources), Profile.load(resources), detectors.toList(), resources).render()
    }

    private fun row(
        document: String,
        id: String
    ): String = document.lines().single { it.startsWith("| $id |") }

    private val long = (1..40).joinToString(" ") { "word$it" }

    private val rules =
        "[[group]]\nid = \"cannot-fail\"\ntitle = \"Cannot fail\"\n[[group]]\nid = \"empty\"\ntitle = \"Empty\"\n" +
            "[[rule]]\nid = \"asserts-only-own-setup\"\ngroup = \"cannot-fail\"\ntitle = \"First\"\n" +
            "detection = \"heuristic\"\n" +
            "baseline = true\n" +
            "principle = \"$long\"\nreferences = [\"paper\", \"missing-reference\"]\n" +
            "[[rule]]\nid = \"expected-from-code-under-test\"\ngroup = \"cannot-fail\"\ntitle = \"Second\"\n" +
            "detection = \"deterministic\"\n" +
            "exemption = \"its own\"\n"

    @Test
    fun `renders a document per catalog and one of the profiles`() {
        write("rules/tests.toml", rules)
        write("rules/commits.toml", "[[rule]]\nid = \"C1\"\n")

        assertThat(render().keys)
            .containsExactlyInAnyOrder("docs/catalog/tests.md", "docs/catalog/commits.md", "docs/catalog/profiles.md")
    }

    @Test
    fun `lists the detection of each rule with its baseline and the profiles of its detectors`() {
        write("rules/tests.toml", rules)

        val document =
            render(
                Fake("asserts-only-own-setup", "kotlin/junit5"),
                Fake("asserts-only-own-setup", "go/testing"),
                Fake("asserts-only-own-setup", "go/testing"),
                Fake("expected-from-code-under-test", "*")
            ).getValue("docs/catalog/tests.md")

        assertThat(row(document, "asserts-only-own-setup"))
            .contains("heuristic, baseline", "go/testing, kotlin/junit5")
            .doesNotContain("all languages")
        assertThat(
            row(document, "expected-from-code-under-test")
        ).contains("deterministic", "all languages").doesNotContain("baseline")
    }

    @Test
    fun `gives each rule of a group a section with its exemption and leaves out a group without rules`() {
        write("rules/tests.toml", rules)

        val document = render().getValue("docs/catalog/tests.md")

        assertThat(
            document
        ).contains(
            "## cannot-fail: Cannot fail",
            "### asserts-only-own-setup: First",
            "### expected-from-code-under-test: Second"
        )
        assertThat(document).contains("`code-slop: allow asserts-only-own-setup <reason>`", "Exemption: its own")
        assertThat(document).doesNotContain("## empty").doesNotContain("## Other rules")
    }

    @Test
    fun `states the judgment of a rule and where a convention applies in the catalog of the tests and of writing`() {
        val rule =
            "[[rule]]\nid = \"fourth-rule\"\ngroup = \"cannot-fail\"\ntitle = \"Fourth\"\n" +
                "detection = \"deterministic\"\nconvention = \"one style\"\njudgment = \"A reader decides.\"\n"
        write("rules/tests.toml", rules + rule)
        write("rules/writing.toml", rule.replace("fourth-rule", "fifth-rule").replace("group = \"cannot-fail\"\n", ""))

        val documents = render()

        val tests = documents.getValue("docs/catalog/tests.md").substringAfter("### fourth-rule: Fourth")
        assertThat(tests).contains("Judgment: A reader decides.", "Convention: one style.", "`[tests] conventions`")
        assertThat(documents.getValue("docs/catalog/writing.md")).contains("`[writing] conventions`")
        assertThat(
            documents.getValue("docs/catalog/tests.md").substringBefore("### fourth-rule")
        ).doesNotContain("Judgment")
    }

    @Test
    fun `states the evidence of a group under its heading`() {
        val area = "[[group]]\nid = \"area\"\ntitle = \"Area\"\nevidence = \"A failing run\"\n"
        val rule = "[[rule]]\nid = \"third-rule\"\ngroup = \"area\"\ntitle = \"Third\"\ndetection = \"judgment\"\n"
        write("rules/review.toml", area + rules + rule)

        val document = render().getValue("docs/catalog/review.md")

        val evidence = document.substringAfter("## area: Area\n\n").substringBefore("\n\n### third-rule: Third")
        assertThat(evidence).endsWith(": A failing run").doesNotContain("\n")
        assertThat(document).contains("## cannot-fail: Cannot fail\n\n### asserts-only-own-setup: First")
    }

    @Test
    fun `links the known references of a rule and names an unknown one, which the catalog check refuses`() {
        write("rules/tests.toml", rules)
        write(
            "rules/references.toml",
            "[[reference]]\nid = \"paper\"\ncitation = \"A paper\"\nurl = \"https://example.org/paper\"\n"
        )

        val document = render().getValue("docs/catalog/tests.md")

        assertThat(document).contains("[A paper](https://example.org/paper)", "- missing-reference\n")
    }

    @Test
    fun `renders the rules without references when the catalog has no references file`() {
        write("rules/tests.toml", rules)

        assertThat(render().getValue("docs/catalog/tests.md")).doesNotContain("](")
    }

    @Test
    fun `names the profiles in which a rule does not apply with their reason`() {
        write("rules/tests.toml", rules)
        write(
            "profiles/go/testing/profile.toml",
            "[[not-applicable]]\nid = \"asserts-only-own-setup\"\nreason = \"Go has no such construct.\"\n" +
                "[[not-applicable]]\nid = \"expected-from-code-under-test\"\nreason = \"Another reason.\"\n"
        )
        write("profiles/kotlin/junit5/profile.toml", "[[rule]]\nid = \"asserts-only-own-setup\"\n")

        val document = render().getValue("docs/catalog/tests.md")
        val first =
            document
                .substringAfter(
                    "### asserts-only-own-setup"
                ).substringBefore("### expected-from-code-under-test")
        val second = document.substringAfter("### expected-from-code-under-test")

        assertThat(first).contains("`go`", "Go has no such construct.").doesNotContain("Another reason.", "`kotlin`")
        assertThat(second).contains("Another reason.").doesNotContain("Go has no such construct.")
    }

    @Test
    fun `wraps the text of a rule at 120 characters`() {
        write("rules/tests.toml", rules)

        val document = render().getValue("docs/catalog/tests.md")

        assertThat(document.lines().filterNot { it.startsWith("|") }).allMatch { it.length <= 120 }
        assertThat(document).contains("word1 word2").contains("word40")
    }

    @Test
    fun `keeps a line of exactly 120 characters and breaks a longer one`() {
        val fits = "a".repeat(59) + " " + "b".repeat(60)
        val longer = "a".repeat(60) + " " + "b".repeat(60)

        assertThat(wrap(fits)).isEqualTo(fits)
        assertThat(wrap(longer).lines()).containsExactly("a".repeat(60), "b".repeat(60))
    }

    @Test
    fun `joins the words with one space`() {
        assertThat(wrap(" a  b ")).isEqualTo("a b")
    }

    @Test
    fun `indents the continuation lines and never leaves a line without a word`() {
        val word = "w".repeat(130)

        assertThat(wrap("$word  $word", indent = "  ").lines()).containsExactly(word, "  $word")
        assertThat(wrap("- a $word", indent = "  ").lines()).containsExactly("- a", "  $word")
    }
}

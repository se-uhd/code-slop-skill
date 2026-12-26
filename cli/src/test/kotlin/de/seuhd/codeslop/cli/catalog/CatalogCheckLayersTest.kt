package de.seuhd.codeslop.cli.catalog

import de.seuhd.codeslop.cli.check.Issue
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.mutation.MutationAdapter
import de.seuhd.codeslop.cli.mutation.MutationReport
import de.seuhd.codeslop.cli.mutation.pitest.PitestAdapter
import de.seuhd.codeslop.cli.support.valuesIn
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.DetectorIssue
import de.seuhd.codeslop.cli.tests.ScanContext
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

/**
 * Each check of the layers of code-slop (ADR 004) in both directions: a case that passes next to a case that the check
 * reports.
 */
class CatalogCheckLayersTest {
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
        override fun parse(report: Path): MutationReport = error("unused")
    }

    private fun write(
        path: String,
        text: String
    ) {
        Files.createDirectories(plugin.resolve(path).parent)
        Files.writeString(plugin.resolve(path), text)
    }

    private fun documents(): Map<String, String> {
        val resources = Resources(plugin)
        return CatalogDocs(Catalog.load(resources), Profile.load(resources), emptyList()).render()
    }

    private fun issues(
        detectors: List<Detector> = emptyList(),
        tools: List<MutationAdapter> = emptyList(),
        documents: Map<String, String>? = null
    ): List<Issue> {
        val check = CatalogCheck(Resources(plugin), detectors, tools, Languages.all)
        return check.check(documents ?: documents()).issues
    }

    private fun rule(
        id: String,
        detection: String = "judgment",
        extra: String = ""
    ) = "[[rule]]\nid = \"$id\"\ntitle = \"A rule\"\ndetection = \"$detection\"\n$extra"

    @Test
    fun `a detector of a known profile among others passes, and one of an unknown profile fails`() {
        write("rules/tests.toml", rule("neverfail-test"))
        write("profiles/kotlin/jvm/profile.toml", "")
        write("profiles/kotlin/junit5/profile.toml", "")
        val name = Fake::class.java.name

        assertThat(
            issues(listOf(Fake("neverfail-test", "kotlin/junit5"))).filter { it.path == name }
        ).isEmpty()
        assertThat(
            issues(listOf(Fake("neverfail-test", "kotlin/other")))
                .filter {
                    it.path == name
                }.map { it.message }
        ).singleElement()
            .matches { "kotlin/other" in it }
    }

    @Test
    fun `a rule that a rule set defines twice fails once, and the rules defined once pass`() {
        write(
            "rules/tests.toml",
            rule("neverfail-test") + rule("undiscovered-test") + rule("neverfail-test")
        )

        val keys = Regex("""[a-z]+(?:-[a-z]+)+""")
        assertThat(issues().map { it.path to keys.findAll(it.message).map { key -> key.value }.toList() })
            .containsExactly("rules/" to listOf("neverfail-test"))
    }

    @Test
    fun `a judgment rule with the detector of another rule passes`() {
        write(
            "rules/tests.toml",
            rule("judged-rule") + rule("neverfail-test", extra = "checked-by = [\"profiles\"]\n")
        )
        write("profiles/kotlin/jvm/profile.toml", "[[rule]]\nid = \"neverfail-test\"\nbad = 'a'\ngood = 'b'\n")

        fun judged(detector: Fake) = issues(listOf(detector)).filter { it.message.startsWith("judged-rule:") }

        assertThat(judged(Fake("neverfail-test", "kotlin/jvm"))).isEmpty()
        assertThat(judged(Fake("judged-rule", "kotlin/jvm")).map { it.path }).containsExactly("rules/tests.toml")
    }

    @Test
    fun `a profile fails for each unknown rule of its entries, its exceptions, and its native tools`() {
        write("rules/tests.toml", rule("neverfail-test"))
        write(
            "profiles/kotlin/jvm/profile.toml",
            "[[rule]]\nid = \"X1\"\n[[rule]]\nid = \"neverfail-test\"\n[[not-applicable]]\nid = \"X2\"\n" +
                "reason = \"r\"\n" +
                "[[native]]\ntool = \"t\"\ncovers = [\"X3\", \"neverfail-test\"]\n"
        )

        assertThat(
            issues()
                .filter { it.path == "profiles/kotlin/jvm/profile.toml" }
                .mapNotNull { Regex("""[XN]\d""").find(it.message)?.value }
        ).containsExactlyInAnyOrder("X1", "X2", "X3")
    }

    @Test
    fun `an example needs a bad and a good text, and a detector of every profile needs one complete profile`() {
        write("rules/tests.toml", rule("neverfail-test", "deterministic", "checked-by = [\"profiles\"]\n"))
        val complete = "[[rule]]\nid = \"neverfail-test\"\nbad = 'a'\ngood = 'b'\n"
        write("profiles/kotlin/jvm/profile.toml", complete)
        write("profiles/kotlin/junit5/profile.toml", complete)
        val all = issues(listOf(Fake("neverfail-test", Detector.ANY)))
        val one = issues(listOf(Fake("neverfail-test", "kotlin/jvm")))
        write("profiles/kotlin/jvm/profile.toml", "[[rule]]\nid = \"neverfail-test\"\nbad = 'a'\n")

        assertThat((issues(listOf(Fake("neverfail-test", "kotlin/jvm"))) - one.toSet()).map { it.path })
            .containsExactly("profiles/kotlin/jvm/profile.toml")
        assertThat(issues(listOf(Fake("neverfail-test", Detector.ANY))) - all.toSet()).isEmpty()
        write("profiles/kotlin/junit5/profile.toml", "[[rule]]\nid = \"neverfail-test\"\ngood = 'b'\n")
        assertThat((issues(listOf(Fake("neverfail-test", Detector.ANY))) - all.toSet()).map { it.path })
            .containsExactly("profiles/")
    }

    @Test
    fun `a mutation tool needs its guide, and a guide needs its tool`() {
        write("mutation/foo/README.md", "# Foo\n")

        assertThat(issues(tools = listOf(Tool("foo")))).isEmpty()
        assertThat(issues(tools = listOf(Tool("bar"))).map { it.path })
            .containsExactly("mutation/bar/README.md", "mutation/foo/")
    }

    @Test
    fun `a general rule fails on the name of a framework or of a native tool of a profile`() {
        write(
            "rules/tests.toml",
            rule("neverfail-test", extra = "principle = \"Run Fancytool before Junit5.\"\n")
        )
        write("profiles/kotlin/junit5/profile.toml", "[[native]]\ntool = \"Fancytool\"\n")

        assertThat(issues().map { it.path to it.message.substringAfterLast(' ') })
            .containsExactlyInAnyOrder("rules/tests.toml" to "Fancytool", "rules/tests.toml" to "junit5")
    }

    @Test
    fun `a general rule fails on each name of the mutation tool PIT`() {
        write("mutation/pitest/README.md", "# PIT\n")
        write("rules/tests.toml", rule("neverfail-test", extra = "principle = \"Run PIT or pitest.\"\n"))

        val found = issues(tools = listOf(PitestAdapter()))

        assertThat(found.map { it.path to it.kind }).containsOnly("rules/tests.toml" to "name-of-a-language-or-tool")
        assertThat(found.flatMap { valuesIn(it.message, "PIT", "pitest") }).containsExactlyInAnyOrder("PIT", "pitest")
    }

    @Test
    fun `a current document passes, a changed one fails, and a document that no rule set renders fails`() {
        write("rules/models.toml", rule("model-order-dependent-flows"))
        val current = documents()

        assertThat(issues(documents = current)).isEmpty()
        assertThat(issues(documents = current + (CatalogDocs.PATH to "old")).map { it.path })
            .containsExactly(CatalogDocs.PATH)
        assertThat(issues(documents = current + ("docs/catalog/a.md" to "x")).map { it.path })
            .containsExactly("docs/catalog/a.md")
    }
}

package de.seuhd.codeslop.cli.catalog

import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.mutation.MutationAdapter
import de.seuhd.codeslop.cli.mutation.MutationReport
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.Finding
import de.seuhd.codeslop.cli.tests.ScanContext
import de.seuhd.codeslop.cli.writing.WritingDetector
import de.seuhd.codeslop.cli.writing.detectors.CharactersDetector
import de.seuhd.codeslop.cli.writing.detectors.WordsDetector
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

/** Each check of the catalog layers in both directions: a case that passes next to a case that the check reports. */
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
        ): List<Finding> = emptyList()
    }

    private class Tool(
        override val tool: String
    ) : MutationAdapter {
        override val languages: Set<String> = emptySet()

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
        return CatalogDocs(Catalog.load(resources), Profile.load(resources), emptyList(), resources).render()
    }

    private fun violations(
        detectors: List<Detector> = emptyList(),
        tools: List<MutationAdapter> = emptyList(),
        writing: List<WritingDetector> = emptyList(),
        documents: Map<String, String>? = null
    ): List<Violation> {
        val check = CatalogCheck(Resources(plugin), detectors, tools, Languages.all, writingDetectors = writing)
        return check.check(documents ?: documents()).violations
    }

    private fun rule(
        id: String,
        detection: String = "judgment",
        extra: String = ""
    ) = "[[rule]]\nid = \"$id\"\ntitle = \"A rule\"\ndetection = \"$detection\"\n$extra"

    @Test
    fun `a detector of a known profile among others passes, and one of an unknown profile fails`() {
        write("rules/tests.toml", rule("runner-skips-test-form"))
        write("profiles/kotlin/jvm/profile.toml", "")
        write("profiles/kotlin/junit5/profile.toml", "")
        val name = Fake::class.java.name

        assertThat(
            violations(listOf(Fake("runner-skips-test-form", "kotlin/junit5"))).filter { it.path == name }
        ).isEmpty()
        assertThat(
            violations(listOf(Fake("runner-skips-test-form", "kotlin/other")))
                .filter {
                    it.path == name
                }.map { it.message }
        ).singleElement()
            .matches { "kotlin/other" in it }
    }

    @Test
    fun `a rule that a catalog defines twice fails once, and the rules defined once pass`() {
        write(
            "rules/tests.toml",
            rule("runner-skips-test-form") + rule("undiscovered-test") + rule("runner-skips-test-form")
        )

        val keys = Regex("""[a-z]+(?:-[a-z]+)+""")
        assertThat(violations().map { it.path to keys.findAll(it.message).map { key -> key.value }.toList() })
            .containsExactly("rules/" to listOf("runner-skips-test-form"))
    }

    @Test
    fun `a judgment rule with the detector of another rule passes`() {
        write(
            "rules/tests.toml",
            rule("judged-rule") + rule("runner-skips-test-form", extra = "checked-by = [\"profiles\"]\n")
        )
        write("profiles/kotlin/jvm/profile.toml", "[[rule]]\nid = \"runner-skips-test-form\"\nbad = 'a'\ngood = 'b'\n")

        fun judged(detector: Fake) = violations(listOf(detector)).filter { it.message.startsWith("judged-rule:") }

        assertThat(judged(Fake("runner-skips-test-form", "kotlin/jvm"))).isEmpty()
        assertThat(judged(Fake("judged-rule", "kotlin/jvm")).map { it.path }).containsExactly("rules/tests.toml")
    }

    @Test
    fun `a profile fails for each unknown rule of its entries, its exceptions, and its native tools`() {
        write("rules/tests.toml", rule("runner-skips-test-form"))
        write(
            "profiles/kotlin/jvm/profile.toml",
            "[[rule]]\nid = \"X1\"\n[[rule]]\nid = \"runner-skips-test-form\"\n[[not-applicable]]\nid = \"X2\"\n" +
                "reason = \"r\"\n" +
                "[[native]]\ntool = \"t\"\ncovers = [\"X3\", \"runner-skips-test-form\"]\n"
        )

        assertThat(
            violations()
                .filter { it.path == "profiles/kotlin/jvm/profile.toml" }
                .mapNotNull { Regex("""[XN]\d""").find(it.message)?.value }
        ).containsExactlyInAnyOrder("X1", "X2", "X3")
    }

    @Test
    fun `an example needs a bad and a good text, and a detector of every profile needs one complete profile`() {
        write("rules/tests.toml", rule("runner-skips-test-form", "deterministic", "checked-by = [\"profiles\"]\n"))
        val complete = "[[rule]]\nid = \"runner-skips-test-form\"\nbad = 'a'\ngood = 'b'\n"
        write("profiles/kotlin/jvm/profile.toml", complete)
        write("profiles/kotlin/junit5/profile.toml", complete)
        val all = violations(listOf(Fake("runner-skips-test-form", Detector.ANY)))
        val one = violations(listOf(Fake("runner-skips-test-form", "kotlin/jvm")))
        write("profiles/kotlin/jvm/profile.toml", "[[rule]]\nid = \"runner-skips-test-form\"\nbad = 'a'\n")

        assertThat((violations(listOf(Fake("runner-skips-test-form", "kotlin/jvm"))) - one.toSet()).map { it.path })
            .containsExactly("profiles/kotlin/jvm/profile.toml")
        assertThat(violations(listOf(Fake("runner-skips-test-form", Detector.ANY))) - all.toSet()).isEmpty()
        write("profiles/kotlin/junit5/profile.toml", "[[rule]]\nid = \"runner-skips-test-form\"\ngood = 'b'\n")
        assertThat((violations(listOf(Fake("runner-skips-test-form", Detector.ANY))) - all.toSet()).map { it.path })
            .containsExactly("profiles/")
    }

    @Test
    fun `a mutation tool needs its guide, and a guide needs its tool`() {
        write("mutation/foo/README.md", "# Foo\n")

        assertThat(violations(tools = listOf(Tool("foo")))).isEmpty()
        assertThat(violations(tools = listOf(Tool("bar"))).map { it.path })
            .containsExactly("mutation/bar/README.md", "mutation/foo/")
    }

    @Test
    fun `a general rule fails on the name of a framework or of a native tool of a profile`() {
        write(
            "rules/tests.toml",
            rule("runner-skips-test-form", extra = "principle = \"Run Fancytool before Junit5.\"\n")
        )
        write("profiles/kotlin/junit5/profile.toml", "[[native]]\ntool = \"Fancytool\"\n")

        assertThat(violations().map { it.path to it.message.substringAfterLast(' ') })
            .containsExactlyInAnyOrder("rules/tests.toml" to "Fancytool", "rules/tests.toml" to "junit5")
    }

    @Test
    fun `a current document passes, a changed one fails, and a document that no catalog renders fails`() {
        write("rules/models.toml", rule("model-order-dependent-flows"))
        val current = documents()

        assertThat(violations(documents = current)).isEmpty()
        assertThat(violations(documents = current + ("docs/catalog/models.md" to "old")).map { it.path })
            .containsExactly("docs/catalog/models.md")
        assertThat(violations(documents = current + ("docs/catalog/a.md" to "x")).map { it.path })
            .containsExactly("docs/catalog/a.md")
    }

    @Test
    fun `a writing rule needs a known detector and complete examples, and a detector needs a rule`() {
        write(
            "rules/writing.toml",
            rule(
                "no-typographic-characters",
                "heuristic",
                "detector = \"words\"\nkinds = [\"doc\", \"commit\"]\nwords = { a = \"b\" }\n" +
                    "examples = [{ kind = \"doc\", bad = \"a\", good = \"b\" }, { kind = \"commit\", bad = \"a\" }]\n"
            )
        )

        assertThat(
            violations(writing = listOf(WordsDetector(), CharactersDetector())).map {
                it.path to
                    (" commit" in it.message)
            }
        ).containsExactlyInAnyOrder("rules/writing.toml" to true, CharactersDetector::class.java.name to false)
        assertThat(violations(writing = listOf(CharactersDetector())).filter { it.path == "rules/writing.toml" })
            .anyMatch { "words" in it.message }
    }
}

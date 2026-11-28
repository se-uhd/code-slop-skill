package de.seuhd.codeslop.cli.catalog

import de.seuhd.codeslop.cli.check.AvoidedWords
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.Finding
import de.seuhd.codeslop.cli.tests.ScanContext
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class CatalogCheckTest {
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

    private fun documents(vararg detectors: Detector): Map<String, String> {
        val resources = Resources(plugin)
        return CatalogDocs(Catalog.load(resources), Profile.load(resources), detectors.toList(), resources).render()
    }

    private fun violations(
        vararg detectors: Detector,
        documents: Map<String, String> = documents(*detectors)
    ): List<String> {
        val check = CatalogCheck(Resources(plugin), detectors.toList(), emptyList(), Languages.all)
        return check.check(documents).violations.map { it.toString() }
    }

    private fun rule(
        id: String,
        detection: String = "deterministic",
        extra: String = ""
    ) = "[[rule]]\nid = \"$id\"\ntitle = \"A rule\"\ndetection = \"$detection\"\n$extra"

    private fun entry(id: String) = "[[rule]]\nid = \"$id\"\nbad = 'a'\ngood = 'b'\n"

    private fun notApplicable(id: String) = "[[not-applicable]]\nid = \"$id\"\nreason = \"r\"\n"

    @Test
    fun `accepts layers that refer to each other`() {
        write("rules/tests.toml", rule("N1") + rule("N2"))
        write("profiles/kotlin/junit5/profile.toml", entry("N1") + notApplicable("N2"))

        assertThat(violations(Fake("N1", "kotlin/junit5"))).isEmpty()
    }

    @Test
    fun `reports unknown rules and profiles, missing examples, and missing coverage`() {
        write("rules/tests.toml", rule("N1") + rule("N2"))
        write("profiles/kotlin/junit5/profile.toml", "[[rule]]\nid = \"X9\"\n")

        val violations = violations(Fake("N1", "kotlin/junit5"), Fake("N7", "kotlin/other"))

        assertThat(violations).anyMatch { "unknown rule N7" in it }
        assertThat(violations).anyMatch { "unknown profile kotlin/other" in it }
        assertThat(violations).anyMatch { "unknown rule X9" in it }
        assertThat(violations).anyMatch { "no bad and good example of N1" in it }
        assertThat(violations).anyMatch { "no detector of N2" in it }
    }

    @Test
    fun `reports a profile without a detector although another profile of its language has one`() {
        write("rules/tests.toml", rule("F6"))
        write("profiles/typescript/jest/profile.toml", "markers = ['jest']\n" + entry("F6"))
        write("profiles/typescript/vitest/profile.toml", "markers = ['vitest']\n")

        val violations = violations(Fake("F6", "typescript/jest"))

        assertThat(violations).hasSize(1)
        assertThat(violations.single()).startsWith("profiles/typescript/vitest/profile.toml: ").contains("F6")
    }

    @Test
    fun `lets a profile for every file of a language cover the others with its detectors and its reasons`() {
        write("rules/tests.toml", rule("I5") + rule("N3") + rule("N5"))
        write("profiles/kotlin/jvm/profile.toml", entry("I5") + notApplicable("N3"))
        write("profiles/kotlin/junit5/profile.toml", "markers = ['org.junit']\n" + entry("N5"))

        assertThat(violations(Fake("I5", "kotlin/jvm"), Fake("N5", "kotlin/junit5"))).isEmpty()
    }

    @Test
    fun `covers a profile for every file by the others of its language, and every profile by a detector of all`() {
        write("rules/tests.toml", rule("N5") + rule("I5"))
        write("profiles/kotlin/jvm/profile.toml", "")
        write("profiles/kotlin/junit5/profile.toml", "markers = ['org.junit']\n" + entry("N5") + entry("I5"))
        write("profiles/kotlin/assertj/profile.toml", "markers = ['org.assertj']\n" + entry("N5"))
        val detectors = arrayOf(Fake("N5", "kotlin/junit5"), Fake("N5", "kotlin/assertj"), Fake("I5", "kotlin/junit5"))

        val gaps = violations(*detectors).filter { "not applicable" in it }
        val all = violations(*detectors, Fake("I5", Detector.ANY)).filter { "not applicable" in it }

        assertThat(gaps.map { it.substringBefore(':') })
            .containsExactly("profiles/kotlin/assertj/profile.toml", "profiles/kotlin/jvm/profile.toml")
        assertThat(all).isEmpty()
    }

    @Test
    fun `names the framework of a profile by the last part of its ID`() {
        assertThat(Profile.bundled.single { it.id == "kotlin/junit5" }.framework).isEqualTo("junit5")
    }

    @Test
    fun `counts a profile as covering a rule that a change is compared by only with its assertions or skips`() {
        write("rules/tests.toml", rule("A2", extra = "checked-by = [\"diff\"]\n"))
        write("profiles/shell/bats/profile.toml", "[diff]\nskips = ['^\\s*skip\\b']\n")
        write("profiles/typescript/jest/profile.toml", "markers = ['jest']\n[diff]\nbuild-files = ['jest.config.*']\n")
        write("profiles/typescript/playwright/profile.toml", "markers = ['@playwright/test']\n")

        val gaps = violations().filter { "A2" in it }

        assertThat(gaps.map { it.substringBefore(':') })
            .containsExactly("profiles/typescript/jest/profile.toml", "profiles/typescript/playwright/profile.toml")
    }

    @Test
    fun `refuses a detection class that it does not know and a judgment rule with a detector`() {
        write("rules/tests.toml", rule("N1", "determinstic") + "[[rule]]\nid = \"N2\"\n" + rule("T1", "judgment"))
        write("profiles/kotlin/jvm/profile.toml", entry("T1"))

        val violations = violations(Fake("T1", "kotlin/jvm"))

        assertThat(violations).anyMatch { it.startsWith("rules/tests.toml: N1:") && "'determinstic'" in it }
        assertThat(violations).anyMatch { it.startsWith("rules/tests.toml: N2:") && "detection" in it }
        assertThat(violations).anyMatch { it.startsWith("rules/tests.toml: T1:") && "detector" in it }
    }

    @Test
    fun `reports each line of a catalog or a profile that uses a word that the repository avoids`() {
        write("rules/tests.toml", "# The gate of the tests.\n" + rule("N1", "judgment", "fix = \"Keep the gate.\"\n"))
        write("profiles/kotlin/junit5/profile.toml", "title = \"The gate of JUnit\"\n")
        val words = AvoidedWords(mapOf("gate" to "check"))
        val check = CatalogCheck(Resources(plugin), emptyList(), emptyList(), Languages.all, words = words)

        val violations = check.check(documents()).violations

        assertThat(violations.map { "${it.path}:${it.line}" })
            .containsExactly("rules/tests.toml:1", "rules/tests.toml:6", "profiles/kotlin/junit5/profile.toml:1")
    }

    @Test
    fun `reports a general rule that names a language or a tool in any field`() {
        write(
            "rules/tests.toml",
            "[[group]]\nid = \"N\"\ntitle = \"Tests of Kotest\"\nevidence = \"A run of Cypress\"\n" +
                rule(
                    "N1",
                    "judgment",
                    "principle = \"A Kotlin-style test\"\nexemption = \"code-slop: allow N1 in Go\"\n"
                )
        )
        write("profiles/kotlin/junit5/profile.toml", "names = [\"Jupiter\"]\nmarkers = ['org.junit']\n")
        write("rules/comments.toml", rule("CM1", "judgment", "fix = \"Run Jupiter.\"\n"))

        assertThat(violations()).containsExactlyInAnyOrder(
            "rules/tests.toml: the group N names Kotest",
            "rules/tests.toml: the evidence of the group N names Cypress",
            "rules/tests.toml: N1: the principle names Kotlin",
            "rules/tests.toml: N1: the exemption names Go",
            "rules/comments.toml: CM1: the fix names Jupiter"
        )
    }

    @Test
    fun `reports a general rule that names a language by another name of its adapter`() {
        write(
            "rules/tests.toml",
            rule(
                "N1",
                "judgment",
                "principle = \"In Bash.\"\nexemption = \"Not in JavaScript.\"\nfix = \"Use Swift.\"\n"
            )
        )

        assertThat(violations()).containsExactlyInAnyOrder(
            "rules/tests.toml: N1: the principle names Bash",
            "rules/tests.toml: N1: the exemption names JavaScript",
            "rules/tests.toml: N1: the fix names Swift"
        )
    }

    @Test
    fun `reports a reference ID that nothing defines and accepts a citation in words`() {
        write(
            "rules/tests.toml",
            rule("N1", "judgment", "references = [\"testsmels\", \"a repository, its decision record 1\"]\n")
        )
        write("rules/references.toml", "[[reference]]\nid = \"testsmells\"\ncitation = \"c\"\nurl = \"u\"\n")
        write("profiles/kotlin/jvm/profile.toml", "[[native]]\ntool = \"t\"\nreferences = [\"junit-guide-typo\"]\n")

        val violations = violations()

        assertThat(violations).hasSize(2)
        assertThat(violations).anySatisfy { assertThat(it).startsWith("rules/tests.toml: N1: ").contains("testsmels") }
        assertThat(violations).anySatisfy {
            assertThat(it).startsWith("profiles/kotlin/jvm/profile.toml: ").contains("junit-guide-typo")
        }
    }

    @Test
    fun `renders the rules of a catalog without groups and reports a document that it does not render`() {
        write("rules/models.toml", rule("M1", "judgment", "principle = \"Model the flow.\"\n"))

        val documents = documents()

        assertThat(documents["docs/catalog/models.md"]).contains("### M1: A rule", "Model the flow.")
        val stale = violations(documents = documents + ("docs/catalog/comments.md" to "old"))

        assertThat(
            stale
        ).singleElement().asString().startsWith("docs/catalog/comments.md: ").doesNotContain("--write-docs")
    }
}

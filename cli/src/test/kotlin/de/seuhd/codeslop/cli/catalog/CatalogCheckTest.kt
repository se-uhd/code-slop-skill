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
        write("rules/tests.toml", rule("runner-skips-test-form") + rule("undiscovered-test"))
        write(
            "profiles/kotlin/junit5/profile.toml",
            entry("runner-skips-test-form") + notApplicable("undiscovered-test")
        )

        assertThat(violations(Fake("runner-skips-test-form", "kotlin/junit5"))).isEmpty()
    }

    @Test
    fun `reports unknown rules and profiles, missing examples, and missing coverage`() {
        write("rules/tests.toml", rule("runner-skips-test-form") + rule("undiscovered-test"))
        write("profiles/kotlin/junit5/profile.toml", "[[rule]]\nid = \"X9\"\n")

        val violations =
            violations(
                Fake("runner-skips-test-form", "kotlin/junit5"),
                Fake("callback-assertion-never-runs", "kotlin/other")
            )

        assertThat(violations).anyMatch { "unknown rule callback-assertion-never-runs" in it }
        assertThat(violations).anyMatch { "unknown profile kotlin/other" in it }
        assertThat(violations).anyMatch { "unknown rule X9" in it }
        assertThat(violations).anyMatch { "no bad and good example of runner-skips-test-form" in it }
        assertThat(violations).anyMatch { "no detector of undiscovered-test" in it }
    }

    @Test
    fun `reports a profile without a detector although another profile of its language has one`() {
        write("rules/tests.toml", rule("retry-hides-flaky-test"))
        write("profiles/typescript/jest/profile.toml", "markers = ['jest']\n" + entry("retry-hides-flaky-test"))
        write("profiles/typescript/vitest/profile.toml", "markers = ['vitest']\n")

        val violations = violations(Fake("retry-hides-flaky-test", "typescript/jest"))

        assertThat(violations).hasSize(1)
        assertThat(
            violations.single()
        ).startsWith("profiles/typescript/vitest/profile.toml: ").contains("retry-hides-flaky-test")
    }

    @Test
    fun `lets a profile for every file of a language cover the others with its detectors and its reasons`() {
        write("rules/tests.toml", rule("fixed-sleep") + rule("assertion-not-awaited") + rule("skip-without-reason"))
        write("profiles/kotlin/jvm/profile.toml", entry("fixed-sleep") + notApplicable("assertion-not-awaited"))
        write("profiles/kotlin/junit5/profile.toml", "markers = ['org.junit']\n" + entry("skip-without-reason"))

        assertThat(
            violations(Fake("fixed-sleep", "kotlin/jvm"), Fake("skip-without-reason", "kotlin/junit5"))
        ).isEmpty()
    }

    @Test
    fun `covers a profile for every file by the others of its language, and every profile by a detector of all`() {
        write("rules/tests.toml", rule("skip-without-reason") + rule("fixed-sleep"))
        write("profiles/kotlin/jvm/profile.toml", "")
        write(
            "profiles/kotlin/junit5/profile.toml",
            "markers = ['org.junit']\n" + entry("skip-without-reason") + entry("fixed-sleep")
        )
        write("profiles/kotlin/assertj/profile.toml", "markers = ['org.assertj']\n" + entry("skip-without-reason"))
        val detectors =
            arrayOf(
                Fake("skip-without-reason", "kotlin/junit5"),
                Fake("skip-without-reason", "kotlin/assertj"),
                Fake("fixed-sleep", "kotlin/junit5")
            )

        val gaps = violations(*detectors).filter { "not applicable" in it }
        val all = violations(*detectors, Fake("fixed-sleep", Detector.ANY)).filter { "not applicable" in it }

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
        write("rules/tests.toml", rule("change-weakens-test", extra = "checked-by = [\"diff\"]\n"))
        write("profiles/shell/bats/profile.toml", "[diff]\nskips = ['^\\s*skip\\b']\n")
        write("profiles/typescript/jest/profile.toml", "markers = ['jest']\n[diff]\nbuild-files = ['jest.config.*']\n")
        write("profiles/typescript/playwright/profile.toml", "markers = ['@playwright/test']\n")

        val gaps = violations().filter { "change-weakens-test" in it }

        assertThat(gaps.map { it.substringBefore(':') })
            .containsExactly("profiles/typescript/jest/profile.toml", "profiles/typescript/playwright/profile.toml")
    }

    @Test
    fun `refuses a detection class that it does not know and a judgment rule with a detector`() {
        write(
            "rules/tests.toml",
            rule("runner-skips-test-form", "determinstic") + "[[rule]]\nid = \"undiscovered-test\"\n" +
                rule("asserts-only-own-setup", "judgment")
        )
        write("profiles/kotlin/jvm/profile.toml", entry("asserts-only-own-setup"))

        val violations = violations(Fake("asserts-only-own-setup", "kotlin/jvm"))

        assertThat(violations).anyMatch {
            it.startsWith("rules/tests.toml: runner-skips-test-form:") &&
                "'determinstic'" in it
        }
        assertThat(violations).anyMatch { it.startsWith("rules/tests.toml: undiscovered-test:") && "detection" in it }
        assertThat(
            violations
        ).anyMatch { it.startsWith("rules/tests.toml: asserts-only-own-setup:") && "detector" in it }
    }

    @Test
    fun `reports each line of a catalog or a profile that uses a word that the repository avoids`() {
        write(
            "rules/tests.toml",
            "# The gate of the tests.\n" + rule("runner-skips-test-form", "judgment", "fix = \"Keep the gate.\"\n")
        )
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
            "[[group]]\nid = \"never-run\"\ntitle = \"Tests of Kotest\"\nevidence = \"A run of Cypress\"\n" +
                rule(
                    "runner-skips-test-form",
                    "judgment",
                    "group = \"never-run\"\nprinciple = \"A Kotlin-style test\"\n" +
                        "exemption = \"code-slop: allow runner-skips-test-form in Go\"\n"
                )
        )
        write("profiles/kotlin/junit5/profile.toml", "names = [\"Jupiter\"]\nmarkers = ['org.junit']\n")
        write("rules/comments.toml", rule("comment-is-a-pointer", "judgment", "fix = \"Run Jupiter.\"\n"))

        assertThat(violations()).containsExactlyInAnyOrder(
            "rules/tests.toml: the group never-run names Kotest",
            "rules/tests.toml: the evidence of the group never-run names Cypress",
            "rules/tests.toml: runner-skips-test-form: the principle names Kotlin",
            "rules/tests.toml: runner-skips-test-form: the exemption names Go",
            "rules/comments.toml: comment-is-a-pointer: the fix names Jupiter"
        )
    }

    @Test
    fun `reports a general rule that names a language by another name of its adapter`() {
        write(
            "rules/tests.toml",
            rule(
                "runner-skips-test-form",
                "judgment",
                "principle = \"In Bash.\"\nexemption = \"Not in JavaScript.\"\nfix = \"Use Swift.\"\n"
            )
        )

        assertThat(violations()).containsExactlyInAnyOrder(
            "rules/tests.toml: runner-skips-test-form: the principle names Bash",
            "rules/tests.toml: runner-skips-test-form: the exemption names JavaScript",
            "rules/tests.toml: runner-skips-test-form: the fix names Swift"
        )
    }

    @Test
    fun `reports a reference ID that nothing defines and accepts a citation in words`() {
        write(
            "rules/tests.toml",
            rule(
                "runner-skips-test-form",
                "judgment",
                "references = [\"testsmels\", \"a repository, its decision record 1\"]\n"
            )
        )
        write("rules/references.toml", "[[reference]]\nid = \"testsmells\"\ncitation = \"c\"\nurl = \"u\"\n")
        write("profiles/kotlin/jvm/profile.toml", "[[native]]\ntool = \"t\"\nreferences = [\"junit-guide-typo\"]\n")

        val violations = violations()

        assertThat(violations).hasSize(2)
        assertThat(violations).anySatisfy {
            assertThat(it).startsWith("rules/tests.toml: runner-skips-test-form: ").contains("testsmels")
        }
        assertThat(violations).anySatisfy {
            assertThat(it).startsWith("profiles/kotlin/jvm/profile.toml: ").contains("junit-guide-typo")
        }
    }

    @Test
    fun `renders the rules of a catalog without groups and reports a document that it does not render`() {
        write("rules/models.toml", rule("model-order-dependent-flows", "judgment", "principle = \"Model the flow.\"\n"))

        val documents = documents()

        assertThat(
            documents["docs/catalog/models.md"]
        ).contains("### model-order-dependent-flows: A rule", "Model the flow.")
        val stale = violations(documents = documents + ("docs/catalog/comments.md" to "old"))

        assertThat(
            stale
        ).singleElement().asString().startsWith("docs/catalog/comments.md: ").doesNotContain("--write-docs")
    }
}

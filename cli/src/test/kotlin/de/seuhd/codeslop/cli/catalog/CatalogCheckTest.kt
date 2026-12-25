package de.seuhd.codeslop.cli.catalog

import de.seuhd.codeslop.cli.check.Issue
import de.seuhd.codeslop.cli.lang.Languages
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
        ): List<DetectorIssue> = emptyList()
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
        return CatalogDocs(Catalog.load(resources), Profile.load(resources), detectors.toList()).render()
    }

    private fun found(
        vararg detectors: Detector,
        documents: Map<String, String> = documents(*detectors)
    ): List<Issue> =
        CatalogCheck(Resources(plugin), detectors.toList(), emptyList(), Languages.all).check(documents).issues

    private fun issues(
        vararg detectors: Detector,
        documents: Map<String, String> = documents(*detectors)
    ): List<String> = found(*detectors, documents = documents).map { it.copy(kind = "").toString() }

    private fun rule(
        id: String,
        detection: String = "deterministic",
        extra: String = ""
    ) = "[[rule]]\nid = \"$id\"\ntitle = \"A rule\"\ndetection = \"$detection\"\n$extra"

    private fun variation(
        id: String?,
        title: String,
        detection: String,
        extra: String = ""
    ) = "[[rule.variation]]\n" + id?.let { "id = \"$it\"\n" }.orEmpty() +
        "title = \"$title\"\ndetection = \"$detection\"\n$extra"

    private fun entry(
        id: String,
        variation: String? = null
    ) = "[[rule]]\nid = \"$id\"\n" + variation?.let { "variation = \"$it\"\n" }.orEmpty() + "bad = 'a'\ngood = 'b'\n"

    private fun notApplicable(
        id: String,
        variation: String? = null
    ) = "[[not-applicable]]\nid = \"$id\"\n" + variation?.let { "variation = \"$it\"\n" }.orEmpty() + "reason = \"r\"\n"

    @Test
    fun `accepts layers that refer to each other`() {
        write("rules/tests.toml", rule("neverfail-test") + rule("undiscovered-test"))
        write(
            "profiles/kotlin/junit5/profile.toml",
            entry("neverfail-test") + notApplicable("undiscovered-test")
        )

        assertThat(issues(Fake("neverfail-test", "kotlin/junit5"))).isEmpty()
    }

    @Test
    fun `reports an unknown default of a rule and a default of any variation`() {
        write(
            "rules/review.toml",
            rule("defect", "judgment", "default = \"maybe\"\n") +
                variation(null, "A wrong value", "judgment", "default = \"off\"\n") +
                rule("injection", "judgment", "default = \"on\"\n") +
                variation("path-traversal", "A path outside the root", "judgment", "default = \"off\"\n") +
                variation("symlink-traversal", "A link outside the root", "judgment", "default = \"never\"\n")
        )

        val issues = found().filter { "default" in it.message }

        assertThat(issues.map { it.kind }).containsOnly("invalid-rule-field")
        val expected =
            listOf(
                listOf("rules/review.toml", "defect", "maybe"),
                listOf("rules/review.toml", "defect", "A wrong value"),
                listOf("rules/review.toml", "injection", "A path outside the root"),
                listOf("rules/review.toml", "injection", "A link outside the root")
            )
        assertThat(
            issues.map {
                listOf(it.path) + valuesIn(it.message, expected.flatten())
            }
        ).containsExactlyInAnyOrderElementsOf(expected)
        val catalog = Catalog.load(Resources(plugin))
        assertThat(listOf("injection", "path-traversal", "defect").map(catalog::enabledByDefault))
            .containsExactly(true, true, true)
    }

    @Test
    fun `reports a tool without a name and a variation that a tool decides and a detector reports`() {
        write(
            "rules/tests.toml",
            rule("neverfail-test", "judgment") + variation(null, "A focused test", "deterministic") +
                variation(null, "A skipped test", "judgment")
        )
        val native = "[[native]]\ntool = \"lint\"\ncovers = [\"neverfail-test\"]\nvariations = [\"A focused test\"]\n"
        write(
            "profiles/kotlin/junit5/profile.toml",
            native + "configured = [{ file = \"lint.yml\" }]\n" + entry("neverfail-test", "A focused test") +
                "[[native]]\ncovers = []\n"
        )

        val issues = issues(Fake("neverfail-test", "kotlin/junit5")).filter { "tool" in it }
        val kinds = found(Fake("neverfail-test", "kotlin/junit5")).filter { "tool" in it.message }.map { it.kind }

        assertThat(kinds).containsExactlyInAnyOrder("detector-of-tool-variation", "tool-without-name")

        assertThat(issues).satisfiesExactlyInAnyOrder(
            { assertThat(it).startsWith("profiles/kotlin/junit5/profile.toml: ").contains("lint", "A focused test") },
            { assertThat(it).startsWith("profiles/kotlin/junit5/profile.toml: ").doesNotContain("lint") }
        )
    }

    @Test
    fun `reports unknown rules and profiles, missing examples, and missing coverage`() {
        write("rules/tests.toml", rule("neverfail-test") + rule("undiscovered-test"))
        write("profiles/kotlin/junit5/profile.toml", "[[rule]]\nid = \"X9\"\n")

        val issues =
            issues(
                Fake("neverfail-test", "kotlin/junit5"),
                Fake("callback-assertion-never-runs", "kotlin/other")
            )

        assertThat(
            found(Fake("neverfail-test", "kotlin/junit5"), Fake("callback-assertion-never-runs", "kotlin/other"))
                .map { it.kind }
        ).contains("detector-of-unknown-rule", "unknown-profile-reference", "detector-without-examples")
        assertThat(issues).anyMatch { "unknown rule callback-assertion-never-runs" in it }
        assertThat(issues).anyMatch { "unknown profile kotlin/other" in it }
        assertThat(issues).anyMatch { "unknown rule X9" in it }
        assertThat(issues).anyMatch { "no bad and good example of neverfail-test" in it }
        assertThat(issues).anyMatch { "no detector of undiscovered-test" in it }
    }

    @Test
    fun `names an uncovered variation by its rule ID alone where no other variation reports the rule ID`() {
        write("rules/tests.toml", rule("flaky-test", "judgment") + variation(null, "A clock", "deterministic"))
        write("profiles/kotlin/jvm/profile.toml", "")

        val issues = issues().filter { it.startsWith("profiles/kotlin/jvm/profile.toml: ") }

        assertThat(issues)
            .singleElement()
            .asString()
            .contains("flaky-test")
            .doesNotContain("A clock")
    }

    @Test
    fun `reports a profile without a detector although another profile of its language has one`() {
        write("rules/tests.toml", rule("neverfail-test"))
        write("profiles/typescript/jest/profile.toml", "markers = ['jest']\n" + entry("neverfail-test"))
        write("profiles/typescript/vitest/profile.toml", "markers = ['vitest']\n")

        val issues = issues(Fake("neverfail-test", "typescript/jest"))

        assertThat(issues).hasSize(1)
        assertThat(
            issues.single()
        ).startsWith("profiles/typescript/vitest/profile.toml: ").contains("neverfail-test")
    }

    @Test
    fun `lets a profile for every file of a language cover the others with its detectors and its reasons`() {
        write("rules/tests.toml", rule("fixed-wait") + rule("assertion-not-awaited") + rule("neverfail-test"))
        write("profiles/kotlin/jvm/profile.toml", entry("fixed-wait") + notApplicable("assertion-not-awaited"))
        write("profiles/kotlin/junit5/profile.toml", "markers = ['org.junit']\n" + entry("neverfail-test"))

        assertThat(
            issues(Fake("fixed-wait", "kotlin/jvm"), Fake("neverfail-test", "kotlin/junit5"))
        ).isEmpty()
    }

    @Test
    fun `covers a profile for every file by the others of its language, and every profile by a detector of all`() {
        write("rules/tests.toml", rule("neverfail-test") + rule("fixed-wait"))
        write("profiles/kotlin/jvm/profile.toml", "")
        write(
            "profiles/kotlin/junit5/profile.toml",
            "markers = ['org.junit']\n" + entry("neverfail-test") + entry("fixed-wait")
        )
        write("profiles/kotlin/assertj/profile.toml", "markers = ['org.assertj']\n" + entry("neverfail-test"))
        val detectors =
            arrayOf(
                Fake("neverfail-test", "kotlin/junit5"),
                Fake("neverfail-test", "kotlin/assertj"),
                Fake("fixed-wait", "kotlin/junit5")
            )

        val gaps = issues(*detectors).filter { "not applicable" in it }
        val all = issues(*detectors, Fake("fixed-wait", Detector.ANY)).filter { "not applicable" in it }

        assertThat(gaps.map { it.substringBefore(':') })
            .containsExactly("profiles/kotlin/assertj/profile.toml", "profiles/kotlin/jvm/profile.toml")
        assertThat(all).isEmpty()
    }

    @Test
    fun `covers each deterministic variation in each profile, and names a variation by its title`() {
        write(
            "rules/tests.toml",
            rule("flaky-test", "judgment") + variation("fixed-wait", "A sleep", "deterministic") +
                variation("fixed-wait", "A wait", "judgment") + variation(null, "A clock", "deterministic") +
                variation(null, "A seed", "deterministic")
        )
        write(
            "profiles/kotlin/jvm/profile.toml",
            entry("fixed-wait", "A sleep") + entry("flaky-test", "A clock") + notApplicable("flaky-test", "A seed")
        )
        write(
            "profiles/typescript/node/profile.toml",
            entry("fixed-wait") + entry("flaky-test", "A coin") +
                "[[native]]\ntool = \"lint\"\ncovers = [\"flaky-test\"]\nvariations = [\"A clock\", \"A die\"]\n"
        )
        val detectors =
            arrayOf(
                Fake("fixed-wait", "kotlin/jvm"),
                Fake("flaky-test", "kotlin/jvm"),
                Fake("fixed-wait", "typescript/node"),
                Fake("flaky-test", "typescript/node")
            )

        val issues = issues(*detectors)
        val node = issues.filter { it.startsWith("profiles/typescript/node/profile.toml: ") }

        assertThat(issues).hasSameSizeAs(node).hasSize(5)
        assertThat(node).anyMatch { "fixed-wait" in it && "\"" !in it && "(" !in it }
        assertThat(node).anyMatch { "\"A coin\"" in it && "flaky-test" in it }
        assertThat(node).anyMatch { "\"A die\"" in it }
        assertThat(node).anyMatch { "fixed-wait (A sleep)" in it && "not applicable" in it }
        assertThat(node).anyMatch { "flaky-test (A seed)" in it && "not applicable" in it }
    }

    @Test
    fun `refuses a detector of judgment variations only, and a baseline beside a deterministic variation`() {
        write(
            "rules/tests.toml",
            rule("flaky-test", "judgment") + variation(null, "A seed", "judgment") +
                rule("fragile-test", "judgment") + variation(null, "A text", "heuristic", "baseline = true\n") +
                variation(null, "A console", "deterministic")
        )

        val issues = issues(Fake("flaky-test", Detector.ANY))

        assertThat(found(Fake("flaky-test", Detector.ANY)).map { it.path to it.kind }).contains(
            "rules/tests.toml" to "detector-of-judgment-rule",
            "rules/tests.toml" to "deterministic-variation-of-baseline-rule"
        )
        assertThat(issues).anyMatch { it.startsWith("rules/tests.toml: flaky-test: ") && "detector" in it }
        assertThat(issues).anyMatch { it.startsWith("rules/tests.toml: fragile-test: ") && "baseline" in it }
    }

    @Test
    fun `refuses two variations of one rule ID with the same title`() {
        write(
            "rules/tests.toml",
            rule("flaky-test", "judgment") + variation(null, "A seed", "judgment") +
                variation(null, "A seed", "judgment") + variation(null, "A clock", "judgment")
        )

        assertThat(issues().filter { "\"A seed\"" in it }).singleElement().matches { "flaky-test" in it }
        assertThat(found().filter { "\"A seed\"" in it.message }.map { it.path to it.kind })
            .containsExactly("rules/" to "duplicate-variation-title")
        assertThat(issues()).noneMatch { "\"A clock\"" in it }
    }

    @Test
    fun `names the framework of a profile by the last part of its ID`() {
        assertThat(Profile.bundled.single { it.id == "kotlin/junit5" }.framework).isEqualTo("junit5")
    }

    @Test
    fun `counts a profile as covering a rule that a change is compared by only with its assertions or skips`() {
        write("rules/tests.toml", rule("neverfail-test", extra = "checked-by = [\"diff\"]\n"))
        write("profiles/shell/bats/profile.toml", "[diff]\nskips = ['^\\s*skip\\b']\n")
        write("profiles/typescript/jest/profile.toml", "markers = ['jest']\n[diff]\nbuild-files = ['jest.config.*']\n")
        write("profiles/typescript/playwright/profile.toml", "markers = ['@playwright/test']\n")

        val gaps = issues().filter { "neverfail-test" in it }

        assertThat(gaps.map { it.substringBefore(':') })
            .containsExactly("profiles/typescript/jest/profile.toml", "profiles/typescript/playwright/profile.toml")
    }

    @Test
    fun `refuses a value of detection that it does not know and a judgment rule with a detector`() {
        write(
            "rules/tests.toml",
            rule("neverfail-test", "determinstic") + "[[rule]]\nid = \"undiscovered-test\"\n" +
                rule("asserts-only-own-setup", "judgment")
        )
        write("profiles/kotlin/jvm/profile.toml", entry("asserts-only-own-setup"))

        val issues = issues(Fake("asserts-only-own-setup", "kotlin/jvm"))

        assertThat(found(Fake("asserts-only-own-setup", "kotlin/jvm")).map { it.kind })
            .contains("invalid-rule-field", "detector-of-judgment-rule")
        assertThat(issues).anyMatch {
            it.startsWith("rules/tests.toml: neverfail-test:") &&
                "'determinstic'" in it
        }
        assertThat(issues).anyMatch { it.startsWith("rules/tests.toml: undiscovered-test:") && "detection" in it }
        assertThat(
            issues
        ).anyMatch { it.startsWith("rules/tests.toml: asserts-only-own-setup:") && "detector" in it }
    }

    @Test
    fun `reports a general rule that names a language or a tool in any field`() {
        write(
            "rules/tests.toml",
            "[[category]]\nid = \"never-run\"\ntitle = \"Tests of Kotest\"\nevidence = \"A run of Cypress\"\n" +
                rule(
                    "neverfail-test",
                    "judgment",
                    "category = \"never-run\"\nprinciple = \"A Kotlin-style test\"\n" +
                        "exemption = \"code-slop: allow neverfail-test in Go\"\n"
                )
        )
        write("profiles/kotlin/junit5/profile.toml", "names = [\"Jupiter\"]\nmarkers = ['org.junit']\n")
        write("rules/comments.toml", rule("comment-is-a-reference", "judgment", "fix = \"Run Jupiter.\"\n"))

        assertThat(found().map { it.kind }).containsOnly("name-of-a-language-or-tool")
        val expected =
            listOf(
                listOf("rules/tests.toml", "never-run", "Kotest"),
                listOf("rules/tests.toml", "evidence", "never-run", "Cypress"),
                listOf("rules/tests.toml", "neverfail-test", "principle", "Kotlin"),
                listOf("rules/tests.toml", "neverfail-test", "exemption", "Go"),
                listOf("rules/comments.toml", "comment-is-a-reference", "fix", "Jupiter")
            )
        assertThat(found().map { listOf(it.path) + valuesIn(it.message, expected.flatten() + "title") })
            .containsExactlyInAnyOrderElementsOf(expected)
    }

    @Test
    fun `reports a general rule that names a language by another name of its adapter`() {
        write(
            "rules/tests.toml",
            rule(
                "neverfail-test",
                "judgment",
                "principle = \"In Bash.\"\nexemption = \"Not in JavaScript.\"\nfix = \"Use Swift.\"\n"
            )
        )

        assertThat(found().map { it.path to it.kind }).containsOnly("rules/tests.toml" to "name-of-a-language-or-tool")
        val expected =
            listOf(
                listOf("rules/tests.toml", "neverfail-test", "principle", "Bash"),
                listOf("rules/tests.toml", "neverfail-test", "exemption", "JavaScript"),
                listOf("rules/tests.toml", "neverfail-test", "fix", "Swift")
            )
        assertThat(
            found().map {
                listOf(it.path) + valuesIn(it.message, expected.flatten())
            }
        ).containsExactlyInAnyOrderElementsOf(expected)
    }

    @Test
    fun `reports a reference ID that nothing defines and accepts a citation in words`() {
        write(
            "rules/tests.toml",
            rule(
                "neverfail-test",
                "judgment",
                "references = [\"testsmels\", \"a repository, its decision record 1\"]\n"
            )
        )
        write("rules/references.toml", "[[reference]]\nid = \"testsmells\"\ncitation = \"c\"\nurl = \"u\"\n")
        write("profiles/kotlin/jvm/profile.toml", "[[native]]\ntool = \"t\"\nreferences = [\"junit-guide-typo\"]\n")

        val issues = issues()

        assertThat(found().map { it.kind }).containsOnly("unknown-reference")
        assertThat(issues).hasSize(2)
        assertThat(issues).anySatisfy {
            assertThat(it).startsWith("rules/tests.toml: neverfail-test: ").contains("testsmels")
        }
        assertThat(issues).anySatisfy {
            assertThat(it).startsWith("profiles/kotlin/jvm/profile.toml: ").contains("junit-guide-typo")
        }
    }

    @Test
    fun `renders the table of a rule set without categories and reports a document that it does not render`() {
        write("rules/models.toml", rule("model-order-dependent-flows", "judgment", "principle = \"Model the flow.\"\n"))

        val documents = documents()

        val document = documents.getValue(CatalogDocs.PATH)
        assertThat(document).contains("## models").doesNotContain("Model the flow.")
        assertThat(MarkdownTable.rows(document, "model-order-dependent-flows"))
            .containsExactly(listOf("model-order-dependent-flows", "A rule", "judgment", ""))
        val stale = issues(documents = documents + ("docs/catalog/comments.md" to "old"))

        assertThat(
            stale
        ).singleElement().asString().startsWith("docs/catalog/comments.md: ").doesNotContain("write-catalog-documents")
    }
}

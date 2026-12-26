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

    private fun List<Issue>.withValues(vararg values: String): List<Triple<String, String, Set<String>>> =
        map { Triple(it.path, it.kind, valuesIn(it.message, *values).toSet()) }

    private fun issues(vararg detectors: Detector): List<String> =
        found(*detectors).map { it.copy(kind = "").toString() }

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

        val issues =
            found().withValues(
                "default",
                "defect",
                "maybe",
                "A wrong value",
                "injection",
                "A path outside the root",
                "A link outside the root"
            )

        val rules = "rules/review.toml"
        assertThat(issues).containsExactlyInAnyOrder(
            Triple(rules, "invalid-rule-field", setOf("default", "defect", "maybe")),
            Triple(rules, "invalid-rule-field", setOf("default", "defect", "A wrong value")),
            Triple(rules, "invalid-rule-field", setOf("default", "injection", "A path outside the root")),
            Triple(rules, "invalid-rule-field", setOf("default", "injection", "A link outside the root"))
        )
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

        val issues =
            found(Fake("neverfail-test", "kotlin/junit5"))
                .withValues("lint", "neverfail-test", "A focused test", "A skipped test")

        val profile = "profiles/kotlin/junit5/profile.toml"
        assertThat(issues).containsExactlyInAnyOrder(
            Triple(profile, "detector-of-tool-variation", setOf("lint", "neverfail-test", "A focused test")),
            Triple(profile, "tool-without-name", emptySet())
        )
    }

    @Test
    fun `reports unknown rules and profiles, missing examples, and missing coverage`() {
        write("rules/tests.toml", rule("neverfail-test") + rule("undiscovered-test"))
        write("profiles/kotlin/junit5/profile.toml", "[[rule]]\nid = \"X9\"\n")

        val issues =
            found(Fake("neverfail-test", "kotlin/junit5"), Fake("callback-assertion-never-runs", "kotlin/other"))
                .withValues(
                    "callback-assertion-never-runs",
                    "kotlin/other",
                    "X9",
                    "neverfail-test",
                    "undiscovered-test"
                )

        val detector = Fake::class.java.name
        val profile = "profiles/kotlin/junit5/profile.toml"
        assertThat(issues).containsExactlyInAnyOrder(
            Triple(detector, "detector-of-unknown-rule", setOf("callback-assertion-never-runs")),
            Triple(detector, "detector-of-unknown-rule", setOf("kotlin/other")),
            Triple(profile, "unknown-profile-reference", setOf("X9")),
            Triple(profile, "detector-without-examples", setOf("neverfail-test")),
            Triple(profile, "deterministic-variation-without-entry", setOf("neverfail-test")),
            Triple(profile, "deterministic-variation-without-entry", setOf("undiscovered-test"))
        )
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

        val gaps = found(*detectors).withValues("neverfail-test", "fixed-wait")
        val all = found(*detectors, Fake("fixed-wait", Detector.ANY))

        assertThat(gaps).containsExactly(
            Triple(
                "profiles/kotlin/assertj/profile.toml",
                "deterministic-variation-without-entry",
                setOf("fixed-wait")
            ),
            Triple("profiles/kotlin/jvm/profile.toml", "deterministic-variation-without-entry", setOf("fixed-wait"))
        )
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

        val issues =
            found(*detectors).withValues(
                "fixed-wait",
                "flaky-test",
                "A sleep",
                "A wait",
                "A clock",
                "A seed",
                "A coin",
                "A die"
            )

        val node = "profiles/typescript/node/profile.toml"
        assertThat(issues).containsExactlyInAnyOrder(
            Triple(node, "unknown-variation-title", setOf("fixed-wait")),
            Triple(node, "unknown-variation-title", setOf("flaky-test", "A coin")),
            Triple(node, "unknown-variation-title", setOf("A die")),
            Triple(node, "deterministic-variation-without-entry", setOf("fixed-wait", "A sleep")),
            Triple(node, "deterministic-variation-without-entry", setOf("flaky-test", "A seed"))
        )
    }

    @Test
    fun `refuses a detector of judgment variations only, and a baseline beside a deterministic variation`() {
        write(
            "rules/tests.toml",
            rule("flaky-test", "judgment") + variation(null, "A seed", "judgment") +
                rule("fragile-test", "judgment") + variation(null, "A text", "heuristic", "baseline = true\n") +
                variation(null, "A console", "deterministic")
        )

        assertThat(found(Fake("flaky-test", Detector.ANY)).withValues("flaky-test", "fragile-test")).contains(
            Triple("rules/tests.toml", "detector-of-judgment-rule", setOf("flaky-test")),
            Triple("rules/tests.toml", "deterministic-variation-of-baseline-rule", setOf("fragile-test"))
        )
    }

    @Test
    fun `refuses two variations of one rule ID with the same title`() {
        write(
            "rules/tests.toml",
            rule("flaky-test", "judgment") + variation(null, "A seed", "judgment") +
                variation(null, "A seed", "judgment") + variation(null, "A clock", "judgment")
        )

        assertThat(found().withValues("flaky-test", "A seed", "A clock"))
            .containsExactly(Triple("rules/", "duplicate-variation-title", setOf("flaky-test", "A seed")))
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

        val issues =
            found(Fake("asserts-only-own-setup", "kotlin/jvm"))
                .withValues(
                    "neverfail-test",
                    "determinstic",
                    "undiscovered-test",
                    "detection",
                    "asserts-only-own-setup"
                )

        assertThat(issues).containsExactlyInAnyOrder(
            Triple("rules/tests.toml", "invalid-rule-field", setOf("neverfail-test", "detection", "determinstic")),
            Triple("rules/tests.toml", "invalid-rule-field", setOf("undiscovered-test", "detection")),
            Triple("rules/tests.toml", "detector-of-judgment-rule", setOf("asserts-only-own-setup"))
        )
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

        assertThat(found().withValues("neverfail-test", "testsmels", "junit-guide-typo")).containsExactlyInAnyOrder(
            Triple("rules/tests.toml", "unknown-reference", setOf("neverfail-test", "testsmels")),
            Triple("profiles/kotlin/jvm/profile.toml", "unknown-reference", setOf("junit-guide-typo"))
        )
    }

    @Test
    fun `renders the table of a rule set without categories`() {
        write("rules/models.toml", rule("model-order-dependent-flows", "judgment", "principle = \"Model the flow.\"\n"))

        val document = documents().getValue(CatalogDocs.PATH)

        assertThat(document).contains("## models").doesNotContain("Model the flow.")
        assertThat(MarkdownTable.rows(document, "model-order-dependent-flows"))
            .containsExactly(listOf("model-order-dependent-flows", "A rule", "judgment", ""))
    }

    @Test
    fun `names writeCatalogDocuments for an outdated document but not for a document that no rule set generates`() {
        write("rules/models.toml", rule("model-order-dependent-flows", "judgment"))
        val documents = mapOf("docs/catalog/rules.md" to "old", "docs/catalog/comments.md" to "old")

        assertThat(found(documents = documents).withValues("writeCatalogDocuments")).containsExactlyInAnyOrder(
            Triple("docs/catalog/rules.md", "outdated-catalog-document", setOf("writeCatalogDocuments")),
            Triple("docs/catalog/comments.md", "outdated-catalog-document", emptySet())
        )
    }
}

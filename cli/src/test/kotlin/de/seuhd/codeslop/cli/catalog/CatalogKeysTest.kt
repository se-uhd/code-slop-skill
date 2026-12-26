package de.seuhd.codeslop.cli.catalog

import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.support.valuesIn
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

/** The checks of the rule IDs of rules and rule categories (ADR 018), each with a fixture that breaks it. */
class CatalogKeysTest {
    @TempDir
    lateinit var plugin: Path

    private fun write(
        path: String,
        text: String
    ) {
        Files.createDirectories(plugin.resolve(path).parent)
        Files.writeString(plugin.resolve(path), text)
    }

    private fun kindsAndValues(
        path: String,
        vararg values: String
    ): List<Pair<String, Set<String>>> {
        val resources = Resources(plugin)
        val documents = CatalogDocs(Catalog.load(resources), Profile.load(resources), emptyList()).render()
        return CatalogCheck(resources, emptyList(), emptyList(), Languages.all)
            .check(documents)
            .issues
            .filter { it.path == path }
            .map { it.kind to valuesIn(it.message, *values).toSet() }
    }

    private fun rule(
        id: String,
        extra: String = ""
    ) = "[[rule]]\nid = \"$id\"\ntitle = \"A rule\"\ndetection = \"judgment\"\n$extra"

    private fun category(
        id: String,
        title: String
    ) = "[[category]]\nid = \"$id\"\ntitle = \"$title\"\n"

    private fun member(category: String) = "category = \"$category\"\n"

    private fun variation(
        id: String?,
        title: String
    ) = "[[rule.variation]]\n" + id?.let { "id = \"$it\"\n" }.orEmpty() +
        "title = \"$title\"\ndetection = \"judgment\"\n"

    @Test
    fun `a rule ID has lowercase words joined by hyphens, and a category of one word needs a title of one word`() {
        write(
            "rules/review.toml",
            category("robustness", "Robustness") + category("correctness", "Functional correctness") +
                category("Bad_Category", "Bad") + rule("fixed", member("robustness")) +
                rule("wait-for-the-reply-of-the-server", member("robustness")) +
                rule("defect", member("correctness")) + rule("Fixed_Sleep", member("Bad_Category")) +
                rule("one-point-per-call", member("robustness"))
        )

        assertThat(kindsAndValues("rules/review.toml", "Fixed_Sleep", "Bad_Category", "correctness"))
            .containsExactlyInAnyOrder(
                "malformed-rule-id" to setOf("Fixed_Sleep"),
                "malformed-rule-id" to setOf("Bad_Category"),
                "malformed-rule-id" to setOf("correctness")
            )
    }

    @Test
    fun `a number word other than one fails in a key`() {
        write("rules/models.toml", rule("two-step-flow") + rule("one-point-per-call") + rule("ten-rules-of-five"))

        assertThat(kindsAndValues("rules/models.toml", "two-step-flow", "two", "ten-rules-of-five", "ten", "five"))
            .containsExactlyInAnyOrder(
                "malformed-rule-id" to setOf("two-step-flow", "two"),
                "malformed-rule-id" to setOf("ten-rules-of-five", "ten"),
                "malformed-rule-id" to setOf("ten-rules-of-five", "five")
            )
    }

    @Test
    fun `a key names one rule or category across the rule sets and differs from each reference`() {
        write("rules/references.toml", "[[reference]]\nid = \"swe-book\"\ncitation = \"A book\"\nurl = \"u\"\n")
        write(
            "rules/tests.toml",
            category("flaky-tests", "Flaky tests") + category("test-design", "Design of tests") +
                rule("fixed-wait", member("flaky-tests")) + rule("eager-test", member("test-design"))
        )
        write(
            "rules/models.toml",
            category("flaky-tests", "Flaky tests") + rule("test-design", member("flaky-tests")) +
                rule("swe-book", member("flaky-tests"))
        )

        assertThat(kindsAndValues("rules/", "flaky-tests", "test-design", "swe-book", "rules/references.toml"))
            .containsExactlyInAnyOrder(
                "duplicate-rule-id" to setOf("flaky-tests"),
                "duplicate-rule-id" to setOf("test-design"),
                "rule-id-that-is-a-reference-id" to setOf("swe-book", "rules/references.toml")
            )
    }

    @Test
    fun `a variation ID has the form of a rule ID and names the variations of one rule only`() {
        write(
            "rules/tests.toml",
            rule("flaky-test") + variation("fixed-wait", "A sleep") + variation("fixed-wait", "A wait") +
                variation("Order_Dependent", "An order") + rule("neverfail-test") +
                variation("fixed-wait", "A copy") + variation("flaky-test", "A rule ID") +
                variation(null, "Without an ID")
        )

        assertThat(kindsAndValues("rules/", "fixed-wait", "flaky-test")).containsExactlyInAnyOrder(
            "duplicate-rule-id" to setOf("fixed-wait"),
            "duplicate-rule-id" to setOf("flaky-test")
        )
        assertThat(kindsAndValues("rules/tests.toml", "Order_Dependent"))
            .containsExactly("malformed-rule-id" to setOf("Order_Dependent"))
    }

    @Test
    fun `a key may hold an abbreviation or the words of a writing rule of ai-slop`() {
        write(
            "rules/models.toml",
            rule("call-api-in-ci") + rule("code-lives-in-model") + rule("test-serves-as-model") + rule("model-in-code")
        )

        assertThat(kindsAndValues("rules/models.toml")).isEmpty()
    }

    @Test
    fun `each rule of a rule set with categories names a category, and each category has a rule`() {
        write(
            "rules/tests.toml",
            category("flaky-tests", "Flaky tests") + category("test-design", "Design of tests") +
                rule("fixed-wait-to-settle", member("flaky-tests")) + rule("eager-test") +
                rule("duplicated-code", member("design"))
        )
        write("rules/models.toml", rule("small-model-named-steps", member("flaky-tests")))

        assertThat(kindsAndValues("rules/tests.toml", "eager-test", "duplicated-code", "test-design"))
            .containsExactlyInAnyOrder(
                "invalid-rule-category" to setOf("eager-test"),
                "invalid-rule-category" to setOf("duplicated-code"),
                "invalid-rule-category" to setOf("test-design")
            )
        assertThat(kindsAndValues("rules/models.toml", "small-model-named-steps", "flaky-tests"))
            .containsExactly("invalid-rule-category" to setOf("small-model-named-steps", "flaky-tests"))
    }
}

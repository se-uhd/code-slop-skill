package de.seuhd.codeslop.cli.catalog

import de.seuhd.codeslop.cli.check.Issue
import de.seuhd.codeslop.cli.lang.Languages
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

    private fun found(documents: Map<String, String>? = null): List<Issue> {
        val resources = Resources(plugin)
        val rendered =
            documents ?: CatalogDocs(Catalog.load(resources), Profile.load(resources), emptyList()).render()
        return CatalogCheck(resources, emptyList(), emptyList(), Languages.all).check(rendered).issues
    }

    private fun issues(documents: Map<String, String>? = null): List<String> =
        found(documents).map { it.copy(kind = "").toString() }

    private fun subjects(
        path: String,
        word: String
    ): List<String> =
        issues().filter { it.startsWith(path) && word in it }.map {
            "$path: " + it.removePrefix("$path: ").split(": ", " has ", " names ").first()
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

        assertThat(found().filter { it.path == "rules/review.toml" }.map { it.kind }).containsOnly("malformed-rule-id")
        assertThat(subjects("rules/review.toml", "lowercase words")).containsExactlyInAnyOrder(
            "rules/review.toml: Fixed_Sleep",
            "rules/review.toml: $RULE_CATEGORY Bad_Category"
        )
        assertThat(subjects("rules/review.toml", "title"))
            .containsExactly("rules/review.toml: $RULE_CATEGORY correctness")
    }

    @Test
    fun `a number word other than one fails in a key`() {
        write("rules/models.toml", rule("two-step-flow") + rule("one-point-per-call") + rule("ten-rules-of-five"))

        val numbers = issues().filter { "number" in it }

        assertThat(found().filter { "number" in it.message }.map { it.kind }).containsOnly("malformed-rule-id")

        assertThat(numbers.map { it.split(": ")[1] })
            .containsExactlyInAnyOrder("two-step-flow", "ten-rules-of-five", "ten-rules-of-five")
        assertThat(numbers.map { it.split(" ").dropWhile { word -> word != "word" }[1] })
            .containsExactlyInAnyOrder("two", "ten", "five")
    }

    @Test
    fun `a key names one rule or category across the rule sets and differs from each reference`() {
        write("rules/references.toml", "[[reference]]\nid = \"swe-book\"\ncitation = \"A book\"\nurl = \"u\"\n")
        write("rules/tests.toml", category("flaky-tests", "Flaky tests") + rule("flaky-tests", member("flaky-tests")))
        write("rules/models.toml", category("flaky-tests", "Flaky tests") + rule("swe-book", member("flaky-tests")))

        val keys = issues().filter { it.startsWith("rules/: the ID") }

        assertThat(found().filter { it.path == "rules/" }.map { it.kind })
            .containsExactlyInAnyOrder("duplicate-rule-id", "rule-id-that-is-a-reference-id")

        assertThat(keys.map { it.split(" ")[3] }).containsExactlyInAnyOrder("flaky-tests", "swe-book")
        assertThat(keys.single { "swe-book" in it }).contains("references.toml")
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

        val shared = issues().filter { it.startsWith("rules/: the ID") }

        assertThat(found().filter { it.path == "rules/" }.map { it.kind }).containsOnly("duplicate-rule-id")

        assertThat(shared.map { it.split(" ")[3] }).containsExactlyInAnyOrder("fixed-wait", "flaky-test")
        assertThat(subjects("rules/tests.toml", "lowercase words"))
            .containsExactly("rules/tests.toml: Order_Dependent")
    }

    @Test
    fun `a key may hold an abbreviation or the words of a writing rule of ai-slop`() {
        write(
            "rules/models.toml",
            rule("call-api-in-ci") + rule("code-lives-in-model") + rule("test-serves-as-model") + rule("model-in-code")
        )

        assertThat(issues().filter { it.startsWith("rules/models.toml") }).isEmpty()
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

        assertThat(
            found().filter { "rule category" in it.message }.map { it.kind }
        ).containsOnly("invalid-rule-category")
        assertThat(subjects("rules/tests.toml", "rule category")).containsExactlyInAnyOrder(
            "rules/tests.toml: eager-test",
            "rules/tests.toml: duplicated-code",
            "rules/tests.toml: $RULE_CATEGORY test-design"
        )
        assertThat(subjects("rules/models.toml", "rule category"))
            .containsExactly("rules/models.toml: small-model-named-steps")
    }
}

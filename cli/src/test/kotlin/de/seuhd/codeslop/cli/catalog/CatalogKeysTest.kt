package de.seuhd.codeslop.cli.catalog

import de.seuhd.codeslop.cli.lang.Languages
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

/** The checks of the keys of the rules and the groups (ADR 015), each with a fixture that breaks it. */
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

    private fun violations(documents: Map<String, String>? = null): List<String> {
        val resources = Resources(plugin)
        val rendered =
            documents ?: CatalogDocs(Catalog.load(resources), Profile.load(resources), emptyList(), resources).render()
        return CatalogCheck(resources, emptyList(), emptyList(), Languages.all)
            .check(rendered)
            .violations
            .map { it.toString() }
    }

    private fun subjects(
        path: String,
        word: String
    ): List<String> =
        violations().filter { it.startsWith(path) && word in it }.map {
            "$path: " + it.removePrefix("$path: ").split(": ", " has ", " names ").first()
        }

    private fun rule(
        id: String,
        extra: String = ""
    ) = "[[rule]]\nid = \"$id\"\ntitle = \"A rule\"\ndetection = \"judgment\"\n$extra"

    private fun group(
        id: String,
        title: String
    ) = "[[group]]\nid = \"$id\"\ntitle = \"$title\"\n"

    private fun member(group: String) = "group = \"$group\"\n"

    @Test
    fun `a rule key has 2 to 5 words, and a group key of one word needs a title of one word`() {
        write(
            "rules/review.toml",
            group("robustness", "Robustness") + group("correctness", "Functional correctness") +
                group("Bad_Group", "Bad") + rule("fixed", member("robustness")) +
                rule("wait-for-the-reply-of-the-server", member("robustness")) +
                rule("follow-the-contract", member("correctness")) + rule("Fixed_Sleep", member("Bad_Group")) +
                rule("one-point-per-call", member("robustness"))
        )

        assertThat(subjects("rules/review.toml", "key has")).containsExactlyInAnyOrder(
            "rules/review.toml: fixed",
            "rules/review.toml: wait-for-the-reply-of-the-server",
            "rules/review.toml: Fixed_Sleep",
            "rules/review.toml: the group Bad_Group"
        )
        assertThat(subjects("rules/review.toml", "title"))
            .containsExactly("rules/review.toml: the group correctness")
    }

    @Test
    fun `a number word other than one fails in a key`() {
        write("rules/models.toml", rule("two-step-flow") + rule("one-point-per-call") + rule("ten-rules-of-five"))

        val numbers = violations().filter { "number" in it }

        assertThat(numbers.map { it.split(": ")[1] })
            .containsExactlyInAnyOrder("two-step-flow", "ten-rules-of-five", "ten-rules-of-five")
        assertThat(numbers.map { it.split(" ").dropWhile { word -> word != "word" }[1] })
            .containsExactlyInAnyOrder("two", "ten", "five")
    }

    @Test
    fun `a key names one rule or group across the catalogs and differs from each reference`() {
        write("rules/references.toml", "[[reference]]\nid = \"swe-book\"\ncitation = \"A book\"\nurl = \"u\"\n")
        write("rules/tests.toml", group("flaky-tests", "Flaky tests") + rule("flaky-tests", member("flaky-tests")))
        write("rules/models.toml", group("flaky-tests", "Flaky tests") + rule("swe-book", member("flaky-tests")))

        val keys = violations().filter { it.startsWith("rules/: the key") }

        assertThat(keys.map { it.split(" ")[3] }).containsExactlyInAnyOrder("flaky-tests", "swe-book")
        assertThat(keys.single { "swe-book" in it }).contains("references.toml")
    }

    @Test
    fun `a key holds no common abbreviation and no phrase that a writing rule of documents finds`() {
        write(
            "rules/writing.toml",
            rule("define-abbreviations", "abbreviations = [\"API\", \"CI\"]\n") +
                "[[rule]]\nid = \"plain-location-wording\"\ntitle = \"A rule\"\ndetection = \"deterministic\"\n" +
                "detector = \"words\"\nkinds = [\"doc\"]\nchecked-by = [\"check-markdown\"]\n" +
                "words = { \"lives in\" = \"is in\", \"serves as\" = \"is\" }\ncandidate-words = [\"lives in\"]\n" +
                "examples = [{ kind = \"doc\", bad = \"It lives in x.\", good = \"It is in x.\" }]\n"
        )
        write(
            "rules/models.toml",
            rule("call-api-in-ci") + rule("code-lives-in-model") + rule("test-serves-as-model") + rule("model-in-code")
        )

        assertThat(subjects("rules/models.toml", "abbreviation"))
            .containsExactly("rules/models.toml: call-api-in-ci", "rules/models.toml: call-api-in-ci")
        assertThat(subjects("rules/models.toml", "plain-location-wording"))
            .containsExactlyInAnyOrder(
                "rules/models.toml: code-lives-in-model",
                "rules/models.toml: test-serves-as-model"
            )
    }

    @Test
    fun `each rule of a catalog with groups names a group, and each group has a rule`() {
        write(
            "rules/tests.toml",
            group("flaky-tests", "Flaky tests") + group("test-design", "Design of tests") +
                rule("fixed-wait-to-settle", member("flaky-tests")) + rule("eager-test") +
                rule("duplicated-tests", member("design"))
        )
        write("rules/models.toml", rule("small-model-named-steps", member("flaky-tests")))

        assertThat(subjects("rules/tests.toml", "group")).containsExactlyInAnyOrder(
            "rules/tests.toml: eager-test",
            "rules/tests.toml: duplicated-tests",
            "rules/tests.toml: the group test-design"
        )
        assertThat(subjects("rules/models.toml", "group"))
            .containsExactly("rules/models.toml: small-model-named-steps")
    }

    @Test
    fun `each entry of a list blocking of the hooks names a writing rule`() {
        write("rules/writing.toml", rule("no-magic-adverbs"))
        write(
            "hooks/texts.toml",
            "[post]\nblocking = [\"no-magic-adverbs\", \"magic-adverbs\"]\n[brief]\nblocking = [\"gone\"]\n"
        )

        assertThat(violations().filter { it.startsWith("hooks/") }.map { it.split(" ").take(5).joinToString(" ") })
            .containsExactly(
                "hooks/texts.toml: [post] blocking names magic-adverbs,",
                "hooks/texts.toml: [brief] blocking names gone,"
            )
    }

    @Test
    fun `a name in the form of an old rule ID fails in the plugin and the documents, and other names pass`() {
        write("rules/tests.toml", rule("fixed-sleep", "fix = \"Unlike I5, wait for the event.\"\n"))
        write("skills/review/SKILL.md", "# Review\n\nRead CM13 and an H1, and the format W3C, I5x, and xI5.\n")
        write("rules/ai-slop/general.md", "The copy of ai-slop names G1 as it is.\n")

        val old = violations(mapOf("docs/catalog/tests.md" to "W52\n")).filter { "old rule" in it }

        assertThat(old.map { it.split(" ").take(3).joinToString(" ") }).containsExactlyInAnyOrder(
            "rules/tests.toml:5: names I5",
            "skills/review/SKILL.md:3: names CM13",
            "docs/catalog/tests.md:1: names W52"
        )
    }
}

package de.seuhd.codeslop.cli.catalog

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.mutation.MutationAdapters
import de.seuhd.codeslop.cli.support.MarkdownTable
import de.seuhd.codeslop.cli.support.valuesIn
import de.seuhd.codeslop.cli.tests.Detectors
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.readText

/**
 * The check of the rule sets of a checkout of code-slop-skill with the detectors and adapters of the jar, and the
 * documents that `gradle :cli:writeCatalogDocuments` writes. A general rule must not name a repository that uses
 * code-slop or that it was measured on (ADR 004).
 */
class CatalogCheckoutTest {
    @TempDir
    lateinit var work: Path

    private fun check(
        root: Path,
        repositories: List<String>
    ): CheckResult {
        val check =
            CatalogCheck(
                Resources.repository(root),
                Detectors.all,
                MutationAdapters.all,
                Languages.all,
                Implementations(root),
                repositories
            )
        return check.check(Resources(root).list("docs/catalog").mapKeys { "docs/catalog/${it.key}" })
    }

    private fun rule(rationale: String) {
        Files.createDirectories(work.resolve("plugins/code-slop/rules"))
        Files.writeString(
            work.resolve("plugins/code-slop/rules/tests.toml"),
            "[[rule]]\nid = \"asserts-only-own-setup\"\ntitle = \"One\"\ndetection = \"judgment\"\n" +
                "rationale = \"$rationale\"\nreferences = [\"shop-app, docs/review.md\"]\n"
        )
    }

    @Test
    fun `passes the check of the rule sets of this checkout`() {
        val checkout = Path.of(System.getProperty("user.dir")).parent

        assertThat(check(checkout, REPOSITORIES).issues).isEmpty()
    }

    @Test
    fun `refuses the name of a repository in a field of a rule and accepts it in its references`() {
        rule("A review of the Shop App found two tests.")

        val result = check(work, listOf("shop-app"))

        assertThat(result.exitCode).isEqualTo(CheckResult.EXIT_ISSUES)
        val named = result.issues.filter { "shop-app" in it.message }
        assertThat(named.map { it.kind }).containsExactly("name-of-a-language-or-tool")
        val expected = listOf("rules/tests.toml", "asserts-only-own-setup", "rationale", "shop-app")
        assertThat(
            named.map { listOf(it.path) + valuesIn(it.message, expected + "references") }
        ).containsExactly(expected)
    }

    @Test
    fun `writes the document of the rule sets, which the check then finds current`() {
        rule("A review found two tests.")

        main(arrayOf(work.toString()))
        val issues = check(work, emptyList()).issues

        assertThat(MarkdownTable.rows(work.resolve(CatalogDocs.PATH).readText(), "asserts-only-own-setup"))
            .containsExactly(listOf("asserts-only-own-setup", "One", "judgment", ""))
        assertThat(issues).isNotEmpty().noneMatch { it.path.startsWith("docs/catalog/") }
    }

    private companion object {
        val REPOSITORIES =
            listOf(
                "coffee-kitty",
                "campus-coffee-consumption",
                "campus",
                "mattermost-plugins",
                "Mattermost",
                "thesis",
                "pi-mail",
                "seuhd-infra",
                "lecture-cut",
                "hallucite",
                "pymarkdown-skill",
                "code-quality-mentor"
            )
    }
}

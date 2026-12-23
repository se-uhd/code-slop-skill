package de.seuhd.codeslop.cli.catalog

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.mutation.MutationAdapters
import de.seuhd.codeslop.cli.tests.Detectors
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

/**
 * The catalog check of a checkout of code-slop-skill with the detectors and adapters of the jar, and the documents that
 * `gradle :cli:writeCatalogDocuments` writes. A general rule must not name a repository that uses code-slop or that it
 * was measured on (ADR 004).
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
    fun `passes the catalog check of this checkout`() {
        val checkout = Path.of(System.getProperty("user.dir")).parent

        assertThat(check(checkout, REPOSITORIES).issues).isEmpty()
    }

    @Test
    fun `refuses the name of a repository in a field of a rule and accepts it in its references`() {
        rule("A review of the Shop App found two tests.")

        val result = check(work, listOf("shop-app"))

        assertThat(result.exitCode).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(result.issues.map { it.toString() }.filter { "shop-app" in it })
            .containsExactly(
                "rules/tests.toml: [name-of-a-language-or-tool] asserts-only-own-setup: the rationale names shop-app"
            )
    }

    @Test
    fun `writes the document of the catalogs, which the check then finds current`() {
        rule("A review found two tests.")

        main(arrayOf(work.toString()))
        val issues = check(work, emptyList()).issues

        assertThat(work.resolve(CatalogDocs.PATH)).content().contains("| asserts-only-own-setup | One | judgment |")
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

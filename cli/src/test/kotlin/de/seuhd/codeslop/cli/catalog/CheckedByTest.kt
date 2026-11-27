package de.seuhd.codeslop.cli.catalog

import de.seuhd.codeslop.cli.lang.Languages
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

/** The field `checked-by` of a deterministic rule outside the test catalog, and what its entries may name. */
class CheckedByTest {
    @TempDir
    lateinit var root: Path

    private fun write(
        path: String,
        text: String
    ) {
        Files.createDirectories(root.resolve(path).parent)
        Files.writeString(root.resolve(path), text)
    }

    private fun violations(rules: String): List<String> {
        write("plugins/code-slop/rules/comments.toml", rules)
        val resources = Resources(root.resolve("plugins/code-slop"))
        val documents = CatalogDocs(Catalog.load(resources), Profile.load(resources), emptyList(), resources).render()
        return CatalogCheck(resources, emptyList(), emptyList(), Languages.all, Implementations(root))
            .check(documents)
            .violations
            .map { it.toString() }
            .filter { "checked-by" in it }
    }

    private fun rule(
        id: String,
        checkedBy: String?
    ) = "[[rule]]\nid = \"$id\"\ntitle = \"A rule\"\ndetection = \"deterministic\"\n" +
        checkedBy?.let { "checked-by = [$it]\n" }.orEmpty()

    @Test
    fun `each entry names a check, a detekt rule, a function of the models, a test, or the profiles`() {
        write("detekt/src/main/kotlin/a/LineComment.kt", "package a\n\nclass LineComment(config: Config) : Rule\n")
        write("models/src/main/kotlin/a/Tlc.kt", "package a\n\ninternal fun parseDot(dot: String) = dot\n")
        write("models/src/test/kotlin/a/GuideTest.kt", "class GuideTest\n")

        val rules =
            rule("CM1", "\"check-comments\", \"detekt:LineComment\"") + rule("CM2", "\"models:parseDot\"") +
                rule("CM3", "\"test:models/src/test/kotlin/a/GuideTest.kt\", \"profiles\"")

        assertThat(violations(rules)).isEmpty()
    }

    @Test
    fun `a rule without the field and an entry that names nothing fail`() {
        val rules = rule("CM1", null) + rule("CM2", "\"detekt:Missing\", \"check-nothing\"")

        val violations = violations(rules)

        assertThat(violations).hasSize(3)
        assertThat(violations[0]).startsWith("rules/comments.toml: CM1: ").contains("checked-by")
        assertThat(violations[1]).startsWith("rules/comments.toml: CM2: ").contains("detekt:Missing")
        assertThat(violations[2]).startsWith("rules/comments.toml: CM2: ").contains("check-nothing")
    }
}

package de.seuhd.codeslop.cli.catalog

import de.seuhd.codeslop.cli.check.Issue
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.support.valuesIn
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

/** The `checked-by` field of a deterministic rule outside the test rule set, and what its entries may name. */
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

    private fun found(rules: String): List<Issue> {
        write("plugins/code-slop/rules/comments.toml", rules)
        val resources = Resources(root.resolve("plugins/code-slop"))
        val documents = CatalogDocs(Catalog.load(resources), Profile.load(resources), emptyList()).render()
        return CatalogCheck(resources, emptyList(), emptyList(), Languages.all, Implementations(root))
            .check(documents)
            .issues
    }

    private fun rule(
        id: String,
        checkedBy: String?
    ) = "[[rule]]\nid = \"$id\"\ntitle = \"A rule\"\ndetection = \"deterministic\"\n" +
        checkedBy?.let { "checked-by = [$it]\n" }.orEmpty()

    @Test
    fun `each entry names a check, a detekt rule, a test, or the profiles`() {
        write("detekt/src/main/kotlin/a/LineComment.kt", "package a\n\nclass LineComment(config: Config) : Rule\n")
        write("detekt/src/test/kotlin/a/LineCommentTest.kt", "class LineCommentTest\n")

        val rules =
            rule("comment-is-a-reference", "\"check-comments\", \"detekt:LineComment\"") +
                rule("short-doc-comment", "\"test:detekt/src/test/kotlin/a/LineCommentTest.kt\", \"profiles\"")

        assertThat(found(rules)).isEmpty()
    }

    @Test
    fun `a rule without the field and an entry that names nothing fail`() {
        write("models/src/main/kotlin/a/Tlc.kt", "package a\n\nclass Tlc\n")
        val entries = listOf("detekt:Missing", "check-nothing", "models:Tlc", "test:detekt/src/test/a/MissingTest.kt")
        val rules =
            rule("comment-is-a-reference", null) + rule("short-reference", entries.joinToString { "\"$it\"" })

        val issues = found(rules)

        assertThat(issues.map { it.path to it.kind }).containsOnly("rules/comments.toml" to "missing-checked-by")
        val values = entries + listOf("comment-is-a-reference", "short-reference", "checked-by")
        assertThat(issues.map { valuesIn(it.message, values).toSet() }).containsExactlyInAnyOrder(
            setOf("comment-is-a-reference", "checked-by"),
            setOf("short-reference", "checked-by", "detekt:Missing"),
            setOf("short-reference", "checked-by", "check-nothing"),
            setOf("short-reference", "checked-by", "models:Tlc"),
            setOf("short-reference", "checked-by", "test:detekt/src/test/a/MissingTest.kt")
        )
    }
}

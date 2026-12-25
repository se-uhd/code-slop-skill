package de.seuhd.codeslop.cli.catalog

import de.seuhd.codeslop.cli.check.Issue
import de.seuhd.codeslop.cli.lang.Languages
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
            .filter { "checked-by" in it.message }
    }

    private fun issues(rules: String): List<String> = found(rules).map { it.copy(kind = "").toString() }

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

        assertThat(issues(rules)).isEmpty()
    }

    @Test
    fun `a rule without the field and an entry that names nothing fail`() {
        write("models/src/main/kotlin/a/Tlc.kt", "package a\n\nclass Tlc\n")
        val rules =
            rule("comment-is-a-reference", null) +
                rule("short-reference", "\"detekt:Missing\", \"check-nothing\", \"models:Tlc\"")

        val issues = issues(rules)

        assertThat(found(rules).map { it.kind }).containsOnly("missing-checked-by")
        assertThat(issues).hasSize(4)
        assertThat(issues[0]).startsWith("rules/comments.toml: comment-is-a-reference: ").contains("checked-by")
        assertThat(issues[1]).startsWith("rules/comments.toml: short-reference: ").contains("detekt:Missing")
        assertThat(issues[2]).startsWith("rules/comments.toml: short-reference: ").contains("check-nothing")
        assertThat(issues[3]).startsWith("rules/comments.toml: short-reference: ").contains("models:Tlc")
    }
}

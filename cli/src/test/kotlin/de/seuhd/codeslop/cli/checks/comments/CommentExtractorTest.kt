package de.seuhd.codeslop.cli.checks.comments

import de.seuhd.codeslop.cli.check.ExemptionComment
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class CommentExtractorTest {
    private val typescript = checkNotNull(Languages.byId("typescript"))
    private val docMarker = CommentSyntax(listOf("/**"), null, null, false, null, emptySet(), false, null, emptyList())
    private val exemptionComment = ExemptionComment(emptyList(), emptySet())

    @Test
    fun `without the conventions of a profile, a comment with a doc marker is a block comment`() {
        val file = SourceFile("a.ts", typescript, "/** One. */\nconst a = 1;\n")

        assertThat(CommentExtractor(CommentSyntax.NONE, exemptionComment).groups(file).map { it.kind })
            .containsExactly(CommentGroup.Kind.BLOCK)
        assertThat(
            CommentExtractor(docMarker, exemptionComment).groups(file).map { it.kind }
        ).containsExactly(CommentGroup.Kind.DOC)
    }

    @Test
    fun `a comment before code on its line is no trailing comment, and a comment after code is one`() {
        val file = SourceFile("a.ts", typescript, "const a = 1;\n/* x */ const b = 2;\nconst c = 3; // y\n")

        val groups = CommentExtractor(docMarker, exemptionComment).groups(file)

        assertThat(groups.map { it.line to it.trailing }).containsExactly(2 to false, 3 to true)
    }

    @Test
    fun `the lines of an exemption comment are no comment text, unless the exemption comment follows other text`() {
        val known = setOf("always-passing-test")
        val bare = ExemptionComment(emptyList(), known)
        val pointer = ExemptionComment(listOf(Regex("ADR-\\d{3} ")), known)
        val file =
            SourceFile(
                "a.ts",
                typescript,
                "// code-slop: allow always-passing-test the fake\n// answers late\n//\n// The rest.\nconst a = 1;\n" +
                    "// ADR-001 code-slop: allow always-passing-test the fake\n// answers late\nconst b = 2;\n"
            )

        val plain = CommentExtractor(docMarker, bare).groups(file)
        val prefixed = CommentExtractor(docMarker, pointer).groups(file)

        assertThat(plain.map { it.text.size }).containsExactly(2, 2)
        assertThat(prefixed.map { it.text.size }).containsExactly(4, 2)
    }
}

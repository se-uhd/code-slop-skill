package de.seuhd.codeslop.cli.checks.comments

import de.seuhd.codeslop.cli.catalog.Profile
import de.seuhd.codeslop.cli.check.SuppressionComment
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/** The lines of comment text that a suppression comment covers in `check-comments`. */
class CommentSuppressionsTest {
    private fun covered(text: String): List<Int> {
        val file = SourceFile("A.kt", Languages.byId("kotlin")!!, text)
        val syntax = CommentSyntax.from(Profile.bundled.single { it.id == "kotlin/comments" }.config)
        val comment = SuppressionComment.from(Config.EMPTY, setOf("no-magic-adverbs"))
        val suppressions = CommentSuppressions(file, CommentExtractor(syntax, comment).groups(file), comment)
        return file.lines.indices
            .map { it + 1 }
            .filter { suppressions.covers("no-magic-adverbs", it) }
    }

    @Test
    fun `a suppression comment inside a doc comment covers the rest of it`() {
        val text =
            "/**\n * The first line.\n * code-slop: allow no-magic-adverbs the mode is named quietly\n" +
                " * It quietly drops.\n */\n" +
                "fun a() = 1\n"

        assertThat(covered(text)).containsExactly(3, 4, 5)
    }

    @Test
    fun `a suppression comment covers the comment below it, and the declaration below it without what follows`() {
        val doc =
            "// code-slop: allow no-magic-adverbs the doc comment names the mode\n/**\n * Flushes quietly.\n */\n" +
                "fun d() = 1 // quietly\n"
        val declaration =
            "// code-slop: allow no-magic-adverbs the parameters name the mode\n@Suppress(\"unused\")\nfun f(\n" +
                "    a: Int, // quietly\n" +
                "    b: Int, // quietly\n) = 1 // quietly\nval g = 2 // quietly\n"
        val blank =
            "// code-slop: allow no-magic-adverbs the field names the mode\n\nval a = 1 // quietly\n" +
                "val b = 2 // quietly\n"

        assertThat(covered(doc)).containsExactly(1, 2, 3, 4)
        assertThat(covered(declaration)).containsExactly(1, 2, 3, 4, 5, 6)
        assertThat(covered(blank)).containsExactly(1, 2, 3)
    }

    @Test
    fun `a suppression comment at the end of a file, after code, or for the file covers what it names`() {
        assertThat(
            covered("// code-slop: allow no-magic-adverbs the field names the mode\nval a = 1 // quietly")
        ).containsExactly(1, 2)
        assertThat(
            covered("val a = 1\n// code-slop: allow no-magic-adverbs nothing follows the comment")
        ).containsExactly(2)
        assertThat(
            covered("val a = 1 // code-slop: allow no-magic-adverbs the value names the mode\nval b = 2 // quietly\n")
        ).containsExactly(1)
        assertThat(
            covered("// code-slop: allow-file no-magic-adverbs the file names the mode\nval a = 1\n")
        ).containsExactly(1, 2, 3)
    }

    @Test
    fun `a suppression comment that continues to the end of its comment covers the declaration below it`() {
        val end =
            "// code-slop: allow no-magic-adverbs the field\n// names the mode\nval a = 1 // quietly\n" +
                "val b = 2 // quietly\n"
        val inside =
            "// code-slop: allow no-magic-adverbs the field\n// names the mode\n//\n// It quietly drops.\n" +
                "val a = 1 // quietly\n"

        assertThat(covered(end)).containsExactly(1, 2, 3)
        assertThat(covered(inside)).containsExactly(1, 2, 3, 4)
    }
}

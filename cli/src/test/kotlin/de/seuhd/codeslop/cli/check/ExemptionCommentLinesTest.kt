package de.seuhd.codeslop.cli.check

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/** Exemption comments that continue on the following lines of the same comment. */
class ExemptionCommentLinesTest {
    private val known = setOf("always-passing-test", "skip-without-reason")
    private val bare = ExemptionComment(emptyList(), known)
    private val pointer =
        ExemptionComment.from(Config(Toml.parse("[exemptions]\nafter = ['ADR-\\d{3} ']\n")), known)

    private fun directives(text: String) =
        bare.directives(SourceFile("src/test/kotlin/ATest.kt", Languages.byId("kotlin")!!, text))

    private fun allow(found: ExemptionComment.Found) = found.directive as ExemptionComment.Allow

    @Test
    fun `a reason continues on the next line of the comment`() {
        val lines = listOf("ADR-039 code-slop: allow skip-without-reason the loser of the race", "retries")

        val found = pointer.read(lines)

        assertThat(found.map { it.first to it.last }).containsExactly(0 to 1)
        assertThat(allow(found.single()).reason).endsWith("race retries")
        assertThat(allow(found.single()).rules).containsExactly("skip-without-reason")
    }

    @Test
    fun `a reason starts on the second line, and its words count for the two words of a reason`() {
        val wrapped = bare.read(listOf("code-slop: allow always-passing-test", "the fake answers late"))
        val alone = bare.read(listOf("code-slop: allow always-passing-test"))

        assertThat(allow(wrapped.single()).reason).isEqualTo("the fake answers late")
        assertThat(alone.single().directive).isInstanceOf(ExemptionComment.Invalid::class.java)
    }

    @Test
    fun `the keys stand on the first line, so a key on the second line is a word of the reason`() {
        val found = bare.read(listOf("code-slop: allow always-passing-test,", "skip-without-reason the fake is late"))

        assertThat(allow(found.single()).rules).containsExactly("always-passing-test")
        assertThat(allow(found.single()).reason).contains("skip-without-reason")
    }

    @Test
    fun `a comment of jq that goes on after a backslash joins the comment on the line after it`() {
        val module = "# code-slop: allow always-passing-test the fake \\\nanswers\n# late\ndef f: 1;\n"

        val found = bare.directives(SourceFile("lib/a.jq", Languages.byId("jq")!!, module))

        assertThat(found.map { it.first to it.last }).containsExactly(1 to 3)
        assertThat(allow(found.single()).reason).endsWith("answers late")
    }

    @Test
    fun `an exemption comment has at most three lines`() {
        val lines = listOf("code-slop: allow always-passing-test one", "two", "three", "four")

        val found = bare.read(lines).single()

        assertThat(found.first to found.last).isEqualTo(0 to 2)
        assertThat(allow(found).reason.split(' ')).containsExactly("one", "two", "three")
    }

    @Test
    fun `an exemption comment stops at an empty comment line`() {
        val found = bare.read(listOf("code-slop: allow always-passing-test fake", "", "answers late")).single()

        assertThat(found.first to found.last).isEqualTo(0 to 0)
        assertThat(found.directive).isInstanceOf(ExemptionComment.Invalid::class.java)
    }

    @Test
    fun `an exemption comment stops at a line with another directive, which starts its own`() {
        val lines =
            listOf(
                "code-slop: allow always-passing-test the fake answers late",
                "code-slop: allow skip-without-reason the record states it",
                "code-slop: follows src/a.ts#apply sha256:0a1b"
            )

        val found = bare.read(lines)

        assertThat(found.map { it.first to it.last }).containsExactly(0 to 0, 1 to 1, 2 to 2)
        assertThat(allow(found[1]).reason.split(' ')).hasSize(4)
    }

    @Test
    fun `a follows marker does not continue`() {
        val found = bare.read(listOf("code-slop: follows src/a.ts#apply sha256:0a1b", "the next line"))

        assertThat(found.map { it.first to it.last }).containsExactly(0 to 0)
    }

    @Test
    fun `line comments on consecutive lines are one comment, and a block comment ends at its closing mark`() {
        val lines =
            "// code-slop: allow always-passing-test the fake\n// answers late\nval a = 1\n" +
                "/* code-slop: allow skip-without-reason the record\n * states the reason\n */\nval b = 2\n"

        val found = directives(lines)

        assertThat(found.map { it.first to it.last }).containsExactly(1 to 2, 4 to 5)
        assertThat(found.map { allow(it).reason.split(' ').size }).containsExactly(4, 5)
    }

    @Test
    fun `an exemption comment after code on its line does not continue on the comment of the next line`() {
        val text = "val a = 1 // code-slop: allow always-passing-test fake\n// answers late\nval b = 2\n"
        val block = "val a = 1 /* code-slop: allow always-passing-test the\n fake answers late */\n"

        val found = directives(text)

        assertThat(found.map { it.first to it.last }).containsExactly(1 to 1)
        assertThat(found.single().directive).isInstanceOf(ExemptionComment.Invalid::class.java)
        assertThat(directives(block).map { it.first to it.last }).containsExactly(1 to 1)
    }

    @Test
    fun `an exemption comment on a later line of a block comment after code continues`() {
        val text = "val a = 1 /* one\n code-slop: allow always-passing-test the fake\n answers late */\n"

        val found = directives(text)

        assertThat(found.map { it.first to it.last }).containsExactly(2 to 3)
    }
}

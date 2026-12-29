package de.seuhd.codeslop.cli.check

import com.sun.management.ThreadMXBean
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.lang.management.ManagementFactory

/** Suppression comments that continue on the following lines of the same comment. */
class SuppressionCommentLinesTest {
    private val known = setOf("neverfail-test", "fragile-test")
    private val bare = SuppressionComment(emptyList(), known)
    private val reference =
        SuppressionComment.from(Config(Toml.parse("[suppressions]\nafter = ['ADR-\\d{3} ']\n")), known)

    private fun directives(text: String) =
        bare.directives(SourceFile("src/test/kotlin/ATest.kt", Languages.byId("kotlin")!!, text))

    private fun allow(found: SuppressionComment.Found) = found.directive as SuppressionComment.Allow

    @Test
    fun `a reason continues on the next line of the comment`() {
        val lines = listOf("ADR-039 code-slop: allow neverfail-test the loser of the race", "retries")

        val found = reference.read(lines)

        assertThat(found.map { it.first to it.last }).containsExactly(0 to 1)
        assertThat(allow(found.single()).reason).endsWith("race retries")
        assertThat(allow(found.single()).rules).containsExactly("neverfail-test")
    }

    @Test
    fun `a reason can start on the second line, and a suppression comment without a reason is invalid`() {
        val wrapped = bare.read(listOf("code-slop: allow neverfail-test", "the fake answers late"))
        val alone = bare.read(listOf("code-slop: allow neverfail-test"))

        assertThat(allow(wrapped.single()).reason).isEqualTo("the fake answers late")
        assertThat(alone.single().directive).isInstanceOf(SuppressionComment.Invalid::class.java)
    }

    @Test
    fun `reads a comment of many lines with memory that grows as the comment does`() {
        val threads = ManagementFactory.getThreadMXBean() as ThreadMXBean
        val allocated = { lines: Int ->
            val file = SourceFile("src/test/kotlin/ATest.kt", Languages.byId("kotlin")!!, "// a line\n".repeat(lines))
            val start = threads.currentThreadAllocatedBytes
            bare.directives(file)
            threads.currentThreadAllocatedBytes - start
        }

        val short = allocated(LINES)
        val long = allocated(4 * LINES)

        assertThat(long).isLessThan(8 * short)
    }

    @Test
    fun `the keys stand on the first line, so a key on the second line is a word of the reason`() {
        val found = bare.read(listOf("code-slop: allow neverfail-test,", "fragile-test the fake is late"))

        assertThat(allow(found.single()).rules).containsExactly("neverfail-test")
        assertThat(allow(found.single()).reason).contains("fragile-test")
    }

    @Test
    fun `a comment of jq that goes on after a backslash joins the comment on the line after it`() {
        val module = "# code-slop: allow neverfail-test the fake \\\nanswers\n# late\ndef f: 1;\n"

        val found = bare.directives(SourceFile("lib/a.jq", Languages.byId("jq")!!, module))

        assertThat(found.map { it.first to it.last }).containsExactly(1 to 3)
        assertThat(allow(found.single()).reason).endsWith("answers late")
    }

    @Test
    fun `a suppression comment has at most three lines`() {
        val lines = listOf("code-slop: allow neverfail-test one", "two", "three", "four")

        val found = bare.read(lines).single()

        assertThat(found.first to found.last).isEqualTo(0 to 2)
        assertThat(allow(found).reason.split(' ')).containsExactly("one", "two", "three")
    }

    @Test
    fun `a suppression comment stops at an empty comment line`() {
        val found = bare.read(listOf("code-slop: allow neverfail-test fake", "", "answers late")).single()

        assertThat(found.first to found.last).isEqualTo(0 to 0)
        assertThat((found.directive as SuppressionComment.Allow).reason).isEqualTo("fake")
    }

    @Test
    fun `a suppression comment stops at a line with another directive, which starts its own`() {
        val lines =
            listOf(
                "code-slop: allow neverfail-test the fake answers late",
                "code-slop: allow neverfail-test the record states it",
                "code-slop: allow-file neverfail-test the record states the reason"
            )

        val found = bare.read(lines)

        assertThat(found.map { it.first to it.last }).containsExactly(0 to 0, 1 to 1, 2 to 2)
        assertThat(allow(found[1]).reason.split(' ')).hasSize(4)
    }

    @Test
    fun `line comments on consecutive lines are one comment, and a block comment ends at its closing mark`() {
        val lines =
            "// code-slop: allow neverfail-test the fake\n// answers late\nval a = 1\n" +
                "/* code-slop: allow neverfail-test the record\n * states the reason\n */\nval b = 2\n"

        val found = directives(lines)

        assertThat(found.map { it.first to it.last }).containsExactly(1 to 2, 4 to 5)
        assertThat(found.map { allow(it).reason.split(' ').size }).containsExactly(4, 5)
    }

    @Test
    fun `a suppression comment after code on its line does not continue on the comment of the next line`() {
        val text = "val a = 1 // code-slop: allow neverfail-test fake\n// answers late\nval b = 2\n"
        val block = "val a = 1 /* code-slop: allow neverfail-test the\n fake answers late */\n"

        val found = directives(text)

        assertThat(found.map { it.first to it.last }).containsExactly(1 to 1)
        assertThat((found.single().directive as SuppressionComment.Allow).reason).isEqualTo("fake")
        assertThat(directives(block).map { it.first to it.last }).containsExactly(1 to 1)
    }

    @Test
    fun `a suppression comment on a later line of a block comment after code continues`() {
        val text = "val a = 1 /* one\n code-slop: allow neverfail-test the fake\n answers late */\n"

        val found = directives(text)

        assertThat(found.map { it.first to it.last }).containsExactly(2 to 3)
    }

    private companion object {
        const val LINES = 5_000
    }
}

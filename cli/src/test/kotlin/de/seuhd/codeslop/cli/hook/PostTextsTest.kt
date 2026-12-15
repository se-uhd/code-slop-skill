package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.support.withCpuTime
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Assertions.assertTimeoutPreemptively
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.function.ThrowingSupplier
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration

/**
 * The text that a post carries when the shell builds it from redirections, process substitutions, heredocs, and
 * expansions. The hook refuses the post or lets it through by this text.
 */
class PostTextsTest {
    @TempDir
    lateinit var work: Path

    @BeforeEach
    fun writeFiles() {
        Files.writeString(work.resolve("body.md"), "From the file.\n")
        Files.writeString(work.resolve("title.txt"), "Title.\n")
    }

    private fun found(command: String): Found = Posts.ofCommand(command, work)

    @ParameterizedTest(name = "{0}")
    @MethodSource("files", "redirections", "expansions")
    fun `checks the text that the shell gives the post`(
        form: String,
        command: String,
        texts: List<String>
    ) {
        val found = found(command)

        assertThat(found.texts.map { it.body }).describedAs(form).isEqualTo(texts)
        assertThat(found.unreadable).describedAs(form).isEmpty()
    }

    @Test
    fun `cannot read a file that only the standard error of a command writes`() {
        val found = found("printf '%s' 'Out.' 2> err.md > out.md; gh pr comment 1 -F out.md; gh pr comment 2 -F err.md")

        assertThat(found.texts.map { it.body }).containsExactly("Out.")
        assertThat(found.unreadable).singleElement().asString().contains("err.md")
    }

    @ParameterizedTest
    @ValueSource(strings = ["-a", "--append"])
    fun `cannot read a file that tee appends to`(option: String) {
        val found = found("printf '%s' 'More.' | tee $option a.md; gh pr comment 1 -F a.md")

        assertThat(found.texts).isEmpty()
        assertThat(found.unreadable).singleElement().asString().contains("a.md")
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "gh pr comment 1 --body 'unterminated",
            "gh pr comment 1 --body-file - <",
            "gh pr comment 1 --body \"unterminated $(cat body.md",
            "gh pr comment 1 --body-file <(cat body.md",
            "gh pr comment 1 --body-file - <<EOF\nno end",
            $$"gh pr comment 1 --body \"${NAME:-${USER\"",
            "gh pr comment 1 --body \"$((1 + (2\"",
            "gh pr comment 1 --body $'open \\",
            "gh pr comment 1 --body `cat body.md",
            "gh pr comment 1 --body x\\",
            ") ) ( (( gh pr comment 1 --body x",
            "x=$(case y in y) gh pr comment 1 --body x;; esac)",
            "gh pr comment 1 --body \"$($($($($($(cat body.md))))))\"",
            "printf x | tee a | tee b | cat a b > a; gh pr comment 1 -F a"
        ]
    )
    fun `ends on a malformed or a deep line within a few seconds`(command: String) {
        val work =
            assertTimeoutPreemptively(
                Duration.ofSeconds(HANG_SECONDS),
                ThrowingSupplier { withCpuTime { found(command) }.second }
            )

        assertThat(work).isLessThan(Duration.ofSeconds(LIMIT))
    }

    @Test
    fun `ends on a long line within a few seconds`() {
        val long =
            "gh pr comment 1 --body \"" + $$"word $X \\\" ".repeat(LONG) + "\" && " + "{ ( true ) } ; ".repeat(LONG)

        val (found, work) =
            assertTimeoutPreemptively(
                Duration.ofSeconds(HANG_SECONDS),
                ThrowingSupplier { withCpuTime { found(long) } }
            )

        assertThat(found.texts).hasSize(1)
        assertThat(work).isLessThan(Duration.ofSeconds(LIMIT))
    }

    private companion object {
        const val LIMIT = 5L
        const val HANG_SECONDS = 60L
        const val LONG = 2000

        private fun case(
            form: String,
            command: String,
            vararg texts: String
        ): Arguments = Arguments.of(form, command, texts.toList())

        @JvmStatic
        fun files(): List<Arguments> =
            listOf(
                case("a redirection right after a word", "printf '%s' 'One.'> a.md; gh pr comment 1 -F a.md", "One."),
                case(
                    "two heredocs on two lines",
                    "cat <<'A' > a.md\nOne.\nA\ncat <<'B' > b.md\nTwo.\nB\n" +
                        "gh pr comment 1 -F a.md; gh pr comment 2 -F b.md",
                    "One.\n",
                    "Two.\n"
                ),
                case("a heredoc with tabs", "gh pr comment 1 --body-file - <<-EOF\n\tIndented.\n\tEOF", "Indented.\n"),
                case(
                    "two process substitutions",
                    "gh api repos/o/r/issues -F title=@<(cat title.txt) -F body=@<(cat body.md)",
                    "Title.\n",
                    "From the file.\n"
                ),
                case(
                    "a subshell in a substitution",
                    "gh pr comment 1 --body \"$( (cat body.md) )\"",
                    "From the file."
                ),
                case(
                    "a substitution in a word",
                    "gh pr create --body \"$(cat body.md) and more\" --title \"$(cat title.txt)\"",
                    "From the file. and more",
                    "Title."
                ),
                case(
                    "cat of the input and a file",
                    "printf '%s' 'In. ' | cat - body.md > c.md; gh pr comment 1 -F c.md",
                    "In. From the file.\n"
                ),
                case(
                    "echo -n and -e",
                    "echo -n 'A' | tee a.md; echo -e 'B' > b.md; gh pr comment 1 -F a.md; gh pr comment 2 -F b.md",
                    "A",
                    "B\n"
                )
            )

        @JvmStatic
        fun redirections(): List<Arguments> =
            listOf(
                case("a file with a number as its name", "printf '%s' 'Two.' > 2; gh pr comment 1 -F 2", "Two."),
                case(
                    "the output and the errors in one file",
                    "printf '%s' 'Both.' >& a.md; gh pr comment 1 -F a.md",
                    "Both."
                ),
                case(
                    "tee after an assignment",
                    "printf '%s' 'Tee.' | LC_ALL=C tee a.md; gh pr comment 1 -F a.md",
                    "Tee."
                ),
                case("a path through the directory .", "printf '%s' 'Dot.' > ./a.md; gh pr comment 1 -F a.md", "Dot."),
                case(
                    "printf after an assignment",
                    "LC_ALL=C printf '%s' 'Env.' > a.md; gh pr comment 1 -F a.md",
                    "Env."
                ),
                case(
                    "tee that passes its input on",
                    "printf '%s' 'On.' | tee a.md | cat > b.md; gh pr comment 1 -F b.md",
                    "On."
                ),
                case(
                    "a heredoc that keeps its tabs",
                    "cat <<EOF > a.md\n\tTab.\nEOF\ngh pr comment 1 -F a.md",
                    "\tTab.\n"
                ),
                case(
                    "the names of two process substitutions",
                    "gh pr comment 1 --body \"$(echo <(true) <(true))\"",
                    "/dev/fd/63 /dev/fd/62"
                )
            )

        @JvmStatic
        fun expansions(): List<Arguments> =
            listOf(
                case(
                    "arithmetic",
                    "gh pr comment 1 --body \"Step $((n + 1)) of $((n * (2 + 1))) works.\"",
                    "Step X of X works."
                ),
                case("nested parameters", $$"gh pr comment 1 --body \"Hi ${NAME:-${USER}} there\"", "Hi X there"),
                case(
                    "special parameters",
                    $$"gh pr comment 1 --body \"Exit $? of $1 by $_who for $1st\"",
                    "Exit X of X by X for Xst"
                ),
                case("a dollar alone", "gh pr comment 1 --body \"Costs $ 5\"", "Costs $ 5"),
                case("a continued line in quotes", "gh pr comment 1 --body \"One \\\n two\"", "One  two"),
                case(
                    "ANSI-C escapes",
                    "gh pr create --body $'Line\\none\\ttab \\q it\\'s' --title T",
                    "Line\none\ttab \\q it's",
                    "T"
                ),
                case("backticks", "gh pr create --body \"`cat body.md`\" --title T", "From the file.", "T")
            )
    }
}

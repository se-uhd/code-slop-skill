package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.Cli
import de.seuhd.codeslop.cli.Terminal
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.support.withCpuTime
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource
import org.junit.jupiter.params.provider.ValueSource
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration

/**
 * The refusals of the push guard for a shell command (ADR 015), through `check-shell-command` in a repository that
 * requires review records. Each row of `variants/hooks/refusals.txt` holds a line, its decision, the kind of its
 * refusal, and the refused part.
 */
class RefusalsTest {
    @TempDir
    lateinit var work: Path

    private val repository by lazy { repository("repo", REQUIRED) }

    private fun repository(
        name: String,
        config: String
    ): Repository =
        Repository(work.resolve(name)).apply {
            write("code-slop.toml", config)
            commit()
        }

    // ADR-017 the exit code of check-shell-command for the command on stdin, and what it prints on stderr
    private fun answer(
        root: Path,
        command: String
    ): Pair<Int, String> {
        val err = ByteArrayOutputStream()
        val input = ByteArrayInputStream(command.toByteArray())
        val terminal = Terminal(PrintStream(ByteArrayOutputStream()), PrintStream(err), root, input)
        return Cli(terminal).run(listOf("check-shell-command")) to err.toString()
    }

    // ADR-015 the guard of a worktree in the temporary directory, which needs no repository, since it reads only words
    private fun guard(root: Path = work): ShellGuard = ShellGuard(root, root.resolve(".git")) { HOOKS }

    @ParameterizedTest
    @MethodSource("rows")
    fun `names the kind and the part of each refusal in the line, and refuses no other line`(row: Row) {
        val refusals = guard().command(row.line).map { it.kind.key to it.part }

        assertThat(refusals).isEqualTo(if (row.refused) listOf(row.kind to row.part) else emptyList())
    }

    @ParameterizedTest
    @MethodSource("sample")
    fun `refuses a line with exit code 1, its kind, and its part, and prints nothing for another`(row: Row) {
        val [code, err] = answer(repository.root, row.line)

        if (row.refused) {
            assertThat(code).isEqualTo(CheckResult.EXIT_ISSUES)
            assertThat(err).startsWith("[${row.kind}] ").contains("`${row.part}`")
        } else {
            assertThat(code to err).isEqualTo(CheckResult.EXIT_CLEAN to "")
        }
    }

    @Test
    fun `lets each refused line run in a repository that does not require review records`() {
        val paused = repository("paused", "[review]\nrequired = false\n")

        val refused = sample().filter { it.refused }

        val answers = refused.map { row -> answer(paused.root, row.line) }

        assertThat(answers).isNotEmpty.containsOnly(CheckResult.EXIT_CLEAN to "")
    }

    @Test
    fun `names each refused part of a line with two of them, each on a line of its own`() {
        val [code, err] = answer(repository.root, "git push --no-verify && rm -rf .git/code-slop/x")

        assertThat(code).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(err.trim().lines().map { it.substringBefore(' ') })
            .containsExactly("[no-verify-option]", "[code-slop-folder-change]")
        assertThat(err).contains("`git push --no-verify`", "`rm -rf .git/code-slop/x`")
    }

    @ParameterizedTest
    @ValueSource(strings = ["tools/hooks", "./tools/hooks/", "{root}/tools/hooks"])
    fun `allows core hooksPath only for the folder of git-hooks-path, also as its absolute path`(value: String) {
        val tools = repository("tools", "[review]\nrequired = true\n\n[hook]\ngit-hooks-path = \"tools/hooks\"\n")
        Files.createDirectories(tools.root.resolve("tools/hooks"))
        val set = { folder: String -> answer(tools.root, "git config core.hooksPath $folder").first }

        assertThat(set(value.replace("{root}", tools.root.toString()))).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(set(".githooks")).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(set(tools.root.resolve(".githooks").toString())).isEqualTo(CheckResult.EXIT_ISSUES)
    }

    @ParameterizedTest
    @ValueSource(strings = ["['.githooks']", "1"])
    fun `refuses each form where git-hooks-path has a value of another type, and names the key, not a folder`(
        value: String
    ) {
        val typed = repository("typed", "$REQUIRED\n[hook]\ngit-hooks-path = $value\n")
        val lines =
            listOf(
                "git push --no-verify origin main",
                "git config core.hooksPath .githooks",
                "git -c core.hooksPath=.githooks status",
                "git config core.hooksPath ''",
                "git config core.hooksPath ${typed.root}",
                "git -c core.hooksPath= status",
                "rm -rf .git/code-slop/reviews",
                "git status"
            )

        val answers = lines.map { answer(typed.root, it) }

        val [refused, runs] = CheckResult.EXIT_ISSUES to CheckResult.EXIT_CLEAN
        assertThat(answers.map { it.first }).containsExactly(*Array(lines.size - 1) { refused }, runs)
        assertThat(answers.subList(1, lines.size - 2)).allSatisfy { [_, err] ->
            assertThat(err).startsWith("[hooks-path-change] ").doesNotContain("``")
        }
        assertThat(answers[1].second).contains("`[hook] git-hooks-path`")
    }

    @Test
    fun `reads the hooks folder only for a command that names core hooksPath`() {
        val guard = ShellGuard(work, work.resolve(".git")) { error("the guard read the hooks folder") }

        val refusals = guard.command("git status && git push origin main && git config user.name A")

        assertThat(refusals).isEmpty()
    }

    @Test
    fun `names the folder by the absolute path of a common Git directory with another name`() {
        val separate = work.resolve("separate")
        Repository(work.resolve("tree")).git("init", "-q", "--separate-git-dir", separate.toString())
        val root = work.resolve("tree").toRealPath()
        val common = separate.toRealPath()
        val guard = ShellGuard(root, common) { HOOKS }

        val inside = guard.command("rm -rf $common/code-slop/reviews")
        val beside = guard.command("rm -rf $common/code-slop-old $common/other")

        assertThat(inside.map { it.kind }).containsExactly(Refusal.Kind.FOLDER)
        assertThat(inside.single().reason).contains("`$common/code-slop/`")
        assertThat(beside).isEmpty()
    }

    @Test
    fun `joins the lines of a backslash and a line break, and keeps a quoted separator in its word`() {
        val lines =
            listOf(
                "git push origin \\\n  --no-verify",
                "git push \"--no-\\\nverify\"",
                "git commit -m \"a \\\"; git push --no-verify\"",
                "git commit -m 'a \\'; git push --no-verify"
            )

        val refusals = lines.map { line -> guard().command(line).map { it.kind } }

        assertThat(refusals).containsExactly(
            listOf(Refusal.Kind.NO_VERIFY),
            listOf(Refusal.Kind.NO_VERIFY),
            emptyList(),
            listOf(Refusal.Kind.NO_VERIFY)
        )
    }

    @Test
    fun `refuses a push after a heredoc, and the words of its body as well`() {
        val line = "cat <<-'END' > a.md\n\tgit push --no-verify\n\tEND\ngit push --no-veri"

        val parts = guard().command(line).map { it.kind to it.part }

        val [body, after] = line.lines().let { it[1].trim() to it.last() }
        assertThat(parts).containsExactly(Refusal.Kind.NO_VERIFY to body, Refusal.Kind.NO_VERIFY to after)
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "echo $((",
            "a[ ",
            "item[x ",
            "declare a[0]=(x) ",
            " \\\n",
            "a=(x \\\n<<E) 'y\n",
            "a=([x]=1)\n",
            "push ",
            "git config --get core.hooksPath "
        ]
    )
    fun `refuses a push after many repetitions of a part, with the push as the part, in linear time`(repeated: String) {
        val line = repeated.repeat(LENGTH / repeated.length) + (if (repeated.endsWith("\n")) "" else "; ") + PUSH

        val [refusals, time] = withCpuTime { guard().command(line).map { it.kind to it.part } }

        assertThat(refusals).containsExactly(Refusal.Kind.NO_VERIFY to PUSH)
        assertThat(time).isLessThan(Duration.ofSeconds(LINEAR_SECONDS))
    }

    @ParameterizedTest
    @ValueSource(strings = ["$((", "$(", "$($PUSH "])
    fun `refuses a push inside a deep nesting of command substitutions or arithmetic in linear time`(opener: String) {
        val depth = LENGTH / "$opener)".length
        val line = "echo " + opener.repeat(depth) + "$($PUSH)" + ")".repeat(depth)

        val [refusals, time] = withCpuTime { guard().command(line).map { it.kind } }

        assertThat(refusals).containsExactly(Refusal.Kind.NO_VERIFY)
        assertThat(time).isLessThan(Duration.ofSeconds(LINEAR_SECONDS))
    }

    @Test
    fun `refuses a push on a line of the body of many heredocs in linear time`() {
        val count = LENGTH / " <<EOF$(echo)\nEOF\n".length
        val line = "cat" + " <<EOF".repeat(count) + "\n" + "$(echo)\nEOF\n".repeat(count - 1) + "$($PUSH)\nEOF"

        val [refusals, time] = withCpuTime { guard().command(line).map { it.kind to it.part } }

        assertThat(refusals).containsExactly(Refusal.Kind.NO_VERIFY to "$($PUSH)")
        assertThat(time).isLessThan(Duration.ofSeconds(LINEAR_SECONDS))
    }

    @Test
    fun `refuses a write into the folder through a path with many names and parent folders in linear time`() {
        val count = LENGTH / "x/../".length
        val path = ".git/" + "x/".repeat(count) + "../".repeat(count) + "code-slop"

        val [refusals, time] = withCpuTime { guard().command("rm -rf $path").map { it.kind to it.part } }

        assertThat(refusals).containsExactly(Refusal.Kind.FOLDER to "rm -rf $path")
        assertThat(time).isLessThan(Duration.ofSeconds(LINEAR_SECONDS))
    }

    @Test
    fun `names the word that names the folder and the folder in the reason of a write`() {
        val refusal = guard().command("cd .git && rm -rf code-slop").single()

        assertThat(refusal.part).isEqualTo("rm -rf code-slop")
        assertThat(refusal.reason).contains("`code-slop`", "`${work.toRealPath().resolve(".git/code-slop")}/`")
    }

    /** A row of the table: the [line], whether the guard refuses it, and the [kind] and [part] of the refusal. */
    data class Row(
        val refused: Boolean,
        val kind: String,
        val part: String,
        val line: String
    ) {
        override fun toString(): String = line
    }

    companion object {
        private const val REQUIRED = "[review]\nrequired = true\n"
        private const val HOOKS = ".githooks"
        private const val LINEAR_SECONDS = 5L
        private const val LENGTH = 1_000_000
        private const val PUSH = "git push origin feat --no-verify"

        private val SAMPLE =
            listOf(
                "git push --no-veri origin feat",
                "git -c core.hooksPath=/dev/null push",
                "echo x > .git/code-slop/x",
                "git push -n origin main",
                "git config core.hooksPath .githooks"
            )

        @JvmStatic
        fun sample(): List<Row> = rows().filter { it.line in SAMPLE }

        /** The rows of `variants/hooks/refusals.txt`. */
        @JvmStatic
        fun rows(): List<Row> =
            checkNotNull(RefusalsTest::class.java.getResource("/variants/hooks/refusals.txt"))
                .readText()
                .lines()
                .filter { it.isNotBlank() && !it.startsWith("#") }
                .map { line ->
                    val columns = line.split('\t').map { it.replace("\\n", "\n").replace("\\t", "\t") }
                    Row(columns[0] == "refuse", columns[1], columns[2], columns[3])
                }
    }
}

package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.support.Repository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Path

/** The checks of a git command in the guard before a shell command (ADR 016). */
class GitWritesTest {
    @TempDir
    lateinit var work: Path

    private val repository by lazy { Repository(work.resolve("repo")) }

    private fun decision(
        line: String,
        directory: Path? = repository.root
    ): TextGuard.Decision? {
        val root = repository.root
        val found = Answers()
        val git = GitWrites(".githooks", Worktrees(root).commonDir(root), "$root")
        ShellCommands.of(line, ShellFiles({ null }, start = root)).commands.forEach { git.check(it, directory, found) }
        return found.decision("claude", null, canAsk = true)
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "git config alias.p push",
            "git config --global alias.p '!git push --no-verify'",
            "git config core.hooksPath /dev/null",
            "git config --unset core.hooksPath",
            "git config --remove-section alias",
            "git -C . config include.path /tmp/alias.cfg"
        ]
    )
    fun `refuses a write of a guarded key with git config in the project repository`(line: String) {
        assertThat(decision(line)).isEqualTo(TextGuard.Decision.Deny(Answers.CONFIG))
    }

    @Test
    fun `refuses a write of a guarded key in an unknown repository, and passes one in another repository`() {
        val other = Repository(work.resolve("fixture"))
        val line = "git config core.hooksPath /dev/null"
        val refused = TextGuard.Decision.Deny(Answers.CONFIG)

        assertThat(decision(line, directory = null)).isEqualTo(refused)
        assertThat(decision($$"git -C \"$X\" config core.hooksPath /dev/null")).isEqualTo(refused)
        assertThat(decision(line, directory = other.root)).isNull()
        assertThat(decision("git -C ../fixture config core.hooksPath /dev/null")).isNull()
    }

    @Test
    fun `asks about a git subcommand from an expansion in the project repository only`() {
        val other = Repository(work.resolve("fixture"))

        assertThat(decision($$"git \"$C\" core.hooksPath /dev/null")).isInstanceOf(TextGuard.Decision.Ask::class.java)
        assertThat(decision($$"git \"$C\" status", directory = other.root)).isNull()
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "git config alias.p",
            "git config --get core.hooksPath",
            "git config core.hooksPath .githooks",
            "git config commit.gpgsign false",
            "git config --global --add safe.directory /work/repo",
            "git -c core.editor=true rebase --continue",
            "git branch -u origin/main",
            "git reflog expire --expire=now --all"
        ]
    )
    fun `passes a git command that writes no guarded key`(line: String) {
        assertThat(decision(line)).isNull()
    }

    @Test
    fun `reads the command that a git subcommand runs in each spelling that Git accepts`() {
        val rebases =
            listOf(
                listOf("-x", "git push", "main"),
                listOf("-xgit push", "main"),
                listOf("--exec=git push", "main"),
                listOf("--ex=git push", "main"),
                listOf("--exe", "git push", "main")
            )

        assertThat(rebases.map { GitWrites.nested("rebase", it) }).containsOnly("git push")
        assertThat(GitWrites.nested("difftool", listOf("--extcmd=git push"))).isEqualTo("git push")
        assertThat(GitWrites.nested("bisect", listOf("run", "git", "push"))).isEqualTo("git push")
        assertThat(GitWrites.nested("submodule", listOf("foreach", "git", "push"))).isEqualTo("git push")
        assertThat(listOf("send-email", "filter-branch").map { GitWrites.nested(it, emptyList()) }).containsOnly("")
        assertThat(GitWrites.nested("grep", listOf("-O", "x"))).isEmpty()
        assertThat(GitWrites.nested("rebase", listOf("main"))).isNull()
        assertThat(GitWrites.nested("status", emptyList())).isNull()
    }
}

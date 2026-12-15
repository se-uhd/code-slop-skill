package de.seuhd.codeslop.cli.hook

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

/** The directory of each command of a shell line, as the parser tracks it for the guard (ADR 016). */
class ShellDirectoriesTest {
    private val root = Path.of("/repo")
    private val sub = root.resolve("sub")
    private val git = root.resolve(".git")
    private val directories = setOf(root, sub, git, Path.of("/tmp"))

    private fun commands(line: String): List<ShellLine.Command> {
        val files = ShellFiles({ null }, start = root, isDirectory = { it in directories })
        return ShellLine(line, files).commands()
    }

    private fun places(line: String): List<Path?> = commands(line).map { it.place() }

    @Test
    fun `does not follow a cd in the string of eval or behind builtin, command, or another word`() {
        assertThat(places("eval cd sub; touch a")).containsExactly(root, root)
        assertThat(places("builtin cd sub; touch a")).containsExactly(root, root)
        assertThat(places("command cd sub; touch a")).containsExactly(root, root)
        assertThat(places("env cd sub; touch a")).containsExactly(root, root)
    }

    @Test
    fun `stays in the directory at pushd -n and changes to the directory that it added at popd`() {
        assertThat(places("pushd -n sub; touch a; popd; touch b")).containsExactly(root, root, root, sub)
    }

    @Test
    fun `loses the directory after a pushd that swaps or rotates the stack, which the tracker does not follow`() {
        assertThat(places("pushd; touch a").last()).isNull()
        assertThat(places("pushd sub; pushd +1; touch a").last()).isNull()
    }

    @Test
    fun `loses the directory after a cd that runs only when an earlier command of its list succeeds or fails`() {
        assertThat(places("cd .git && false && cd /tmp; touch a")).containsExactly(root, git, git, null)
        assertThat(places("cd .git && true || cd /tmp; touch b")).containsExactly(root, git, git, null)
        assertThat(places("(true) || cd sub; touch a").last()).isNull()
        assertThat(places("make || cd sub && touch a")).containsExactly(root, root, null)
    }

    @Test
    fun `keeps a cd after && behind another command for the commands that && joins after it, up to another operator`() {
        assertThat(places("make && cd sub && touch a | cat && touch b; touch c"))
            .containsExactly(root, root, sub, sub, sub, null)
        assertThat(places("make && cd sub || touch a")).containsExactly(root, root, null)
        assertThat(places("(make && cd sub && touch a); touch b")).containsExactly(root, root, sub, root)
        assertThat(places("make && cd sub && cd ..; touch a")).containsExactly(root, root, sub, root)
    }

    @Test
    fun `loses the directory after a cd behind another command unless it leads back to the directory of the list`() {
        assertThat(places("cd /tmp && true && cd /tmp; touch a").last()).isEqualTo(Path.of("/tmp"))
        assertThat(places("cd .git && make && cd ..; touch a").last()).isNull()
    }

    @Test
    fun `keeps the directory after a cd or pushd to a path that is not a directory, as bash and zsh do`() {
        assertThat(places("cd missing; touch a")).containsExactly(root, root)
        assertThat(places("cd missing\ntouch a")).containsExactly(root, root)
        assertThat(places("(cd missing; touch a); touch b")).containsExactly(root, root, root)
        assertThat(places("pushd missing; touch a")).containsExactly(root, root)
        assertThat(places("cd sub; cd missing; cd -; touch a")).containsExactly(root, sub, sub, root)
    }

    @Test
    fun `runs the commands that && joins after a cd that fails in its target, and the others where the cd ran`() {
        val missing = root.resolve("missing")

        assertThat(places("cd missing && touch a | cat && touch b; touch c"))
            .containsExactly(root, missing, missing, missing, root)
        assertThat(places("cd missing && cd sub; touch a")).containsExactly(root, missing, root)
        assertThat(places("cd missing && touch a || touch b")).containsExactly(root, missing, root)
        assertThat(places("make && cd sub && cd missing && touch a; touch b"))
            .containsExactly(root, root, sub, sub.resolve("missing"), null)
    }

    @Test
    fun `runs a list of directory changes as bash does, by the targets that are directories before the line`() {
        assertThat(places("cd missing || cd .git; touch a")).containsExactly(root, root, git)
        assertThat(places("cd missing || cd .git && touch a")).containsExactly(root, root, git)
        assertThat(places("pushd missing || pushd .git; touch a")).containsExactly(root, root, git)
        assertThat(places("cd missing && cd sub || cd .git; touch a").last()).isEqualTo(git)
        assertThat(places("cd sub && cd missing || cd ../.git; touch a").last()).isEqualTo(git)
        assertThat(places("cd missing || (cd .git; touch a)").last()).isEqualTo(git)
        assertThat(places("cd sub || cd .git && touch a; touch b")).containsExactly(root, sub, sub, sub)
        assertThat(places("cd sub || cd missing && cd ..; touch a").last()).isEqualTo(root)
    }

    @Test
    fun `loses the directory after a cd at the end of a pipeline or in a list in the background`() {
        assertThat(places("echo | cd sub; touch a")).containsExactly(root, root, null)
        assertThat(places("cd sub | cat; touch a")).containsExactly(root, root, root)
        assertThat(places("cd sub |& cat; touch a")).containsExactly(root, root, root)
        assertThat(places("cd sub & touch a")).containsExactly(root, null)
        assertThat(places("cd sub && make & touch a")).containsExactly(root, sub, null)
        assertThat(places("make & touch a")).containsExactly(root, root)
    }

    @Test
    fun `gives each command in an unknown directory the directory changes behind it`() {
        val moves = commands($$"make && cd .git/c*; cd \"$X\"; touch a").last().moves

        assertThat(moves).containsExactly(
            ShellDirectories.Move(root, ".git/c*"),
            ShellDirectories.Move(null, ShellLine.MARK)
        )
        assertThat(commands($$"cd \"$X\"; cd /tmp && touch a; (cd sub); touch b").map { it.moves.size })
            .containsExactly(0, 1, 2, 2, 2)
    }

    @Test
    fun `goes to the worktree that git rev-parse --show-toplevel prints, and to none from the Git directory`(
        @TempDir work: Path
    ) {
        Files.createDirectories(work.resolve(".git/hooks"))
        Files.createDirectories(work.resolve("app/lib"))
        val top = "cd \"$(git rev-parse --show-toplevel)\" && touch a"

        fun last(line: String): Path? = ShellLine(line, ShellFiles({ null }, start = work)).commands().last().place()

        assertThat(last("cd app/lib && $top")).isEqualTo(work)
        assertThat(last("cd .git/hooks && $top")).isNull()
    }

    @Test
    fun `reads a brace list in a cd target as written`() {
        assertThat(places("cd {sub,}; touch a")).containsExactly(root, root)
    }

    @Test
    fun `loses the directory after a relative cd while CDPATH is set, and keeps it for a rooted one`() {
        val files = ShellFiles({ null }, start = root, cdpath = true, isDirectory = { it in directories })

        assertThat(ShellLine("cd sub; touch a; cd /tmp; touch b", files).commands().map { it.place() })
            .containsExactly(root, null, null, null)
        assertThat(ShellLine("cd ./sub; touch a", files).commands().map { it.place() }).containsExactly(root, sub)
    }
}

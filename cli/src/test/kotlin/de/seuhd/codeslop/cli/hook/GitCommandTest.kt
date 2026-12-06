package de.seuhd.codeslop.cli.hook

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/** The words of a command of git as the guard of a push reads them (ADR 016). */
class GitCommandTest {
    private fun of(line: String): GitCommand = checkNotNull(GitCommand.of(line.split(' ')))

    @Test
    fun `reads the directory of -C in the same word as the option`() {
        val git = of("git -Csub push origin")

        assertThat(git).isEqualTo(GitCommand(listOf("sub"), emptyList(), "push", listOf("origin")))
    }

    @Test
    fun `reads a command of git without a subcommand, also one that ends with -C and no directory`() {
        val commands = listOf("git --no-pager", "git -C").map(::of)

        assertThat(commands).containsExactly(
            GitCommand(emptyList(), listOf("--no-pager"), null, emptyList()),
            GitCommand(emptyList(), listOf("-C"), null, emptyList())
        )
    }

    @Test
    fun `takes the remote of a push from --repo when no word after the options names one`() {
        val remotes = listOf("git push --repo up", "git push --repo=up -q").map { of(it).remote }

        assertThat(remotes).containsExactly("up", "up")
    }

    @Test
    fun `counts an option without a name and a short option that git push does not name as unknown`() {
        assertThat(of("git push --=x -=y -z -q --force origin").unknownOptions).containsExactly("--=x", "-=y", "-z")
    }
}

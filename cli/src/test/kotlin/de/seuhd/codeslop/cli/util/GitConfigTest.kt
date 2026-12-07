package de.seuhd.codeslop.cli.util

import de.seuhd.codeslop.cli.support.Repository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/** The configuration of Git that one Git process reads, against the answers of `git config` and `git remote`. */
class GitConfigTest {
    @TempDir
    lateinit var work: Path

    private val repository by lazy { Repository(work.resolve("repo")) }

    private fun lines(vararg args: String): List<String>? = Git.run(repository.root, *args)?.lines()

    @Test
    fun `gives each value as git config does, with the case of a key only in its subsection`() {
        repository.git("config", "branch.Main.pushRemote", "mirror")
        repository.git("config", "--add", "remote.origin.push", "refs/heads/a")
        repository.git("config", "--add", "remote.origin.push", "refs/heads/b")
        repository.git("config", "alias.st", "status")
        repository.git("config", "--add", "alias.st", "stash")

        val config = GitConfig.read(repository.root)

        assertThat(config.get("BRANCH.Main.PUSHREMOTE")).isEqualTo("mirror")
        assertThat(config.get("branch.main.pushRemote")).isNull()
        assertThat(config.get("alias.ST")).isEqualTo(lines("config", "--get", "alias.ST")?.single()).isEqualTo("stash")
        assertThat(config.all("remote.origin.push"))
            .isEqualTo(lines("config", "--get-all", "remote.origin.push"))
            .containsExactly("refs/heads/a", "refs/heads/b")
    }

    @Test
    fun `gives a key without a value the empty value, and an empty configuration for a missing directory`() {
        val config = GitConfig.parse("alias.flag\u0000core.bare\nfalse\u0000")

        assertThat(config.get("alias.flag")).isEmpty()
        assertThat(config.get("core.bare")).isEqualTo("false")
        assertThat(GitConfig.read(work.resolve("missing")).remotes).isEmpty()
    }

    @Test
    fun `names the remotes of the configuration as git remote does`() {
        repository.git("remote", "add", "zeta", "gh:se-uhd/repo")
        repository.git("remote", "add", "alpha", "https://example.org/a")
        repository.git("config", "remote.my.dotted.fetch", "+refs/heads/*:refs/remotes/my.dotted/*")
        repository.git("config", "remote.cleared.url", "")
        repository.git("config", "remote.pushDefault", "zeta")

        val config = GitConfig.read(repository.root)

        assertThat(config.remotes).isEqualTo(lines("remote")).containsExactly("alpha", "cleared", "my.dotted", "zeta")
    }

    @Test
    fun `writes a key in the form of git config --list`() {
        assertThat(GitConfig.canonical("Branch.Feat/X.PushRemote")).isEqualTo("branch.Feat/X.pushremote")
        assertThat(GitConfig.canonical("remote.My.Dotted.URL")).isEqualTo("remote.My.Dotted.url")
        assertThat(GitConfig.canonical("Remote.PushDefault")).isEqualTo("remote.pushdefault")
    }
}

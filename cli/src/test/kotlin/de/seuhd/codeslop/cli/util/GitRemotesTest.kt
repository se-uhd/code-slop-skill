package de.seuhd.codeslop.cli.util

import de.seuhd.codeslop.cli.support.Repository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

/**
 * The URLs of the remotes and of a push, against the URLs that `git push --dry-run` pushes to and that
 * `git remote get-url` gives. The remotes are bare repositories, so that Git can push to each URL.
 */
class GitRemotesTest {
    @TempDir
    lateinit var work: Path

    private val repository by lazy {
        Repository(work.resolve("repo")).apply {
            write("a.txt", "a\n")
            commit()
        }
    }

    private fun bare(name: String): String {
        val dir = Files.createDirectories(work.resolve(name))
        Repository.bare(dir)
        return dir.toRealPath().toString()
    }

    private fun pushedTo(name: String): List<String> =
        Git
            .exec(repository.root, listOf("push", "--porcelain", "--dry-run", "--no-verify", name, "HEAD:refs/heads/m"))
            ?.text
            .orEmpty()
            .lines()
            .filter { it.startsWith("To ") }
            .map { it.removePrefix("To ") }

    private fun lines(vararg args: String): List<String> = Git.run(repository.root, *args)?.lines().orEmpty()

    @Test
    fun `gives the URLs that git pushes to and fetches from after an empty value that clears the values before it`() {
        val (a, b, c) = listOf(bare("a.git"), bare("b.git"), bare("c.git"))
        repository.git("remote", "add", "origin", a)
        repository.git("config", "--add", "remote.origin.pushurl", b)
        repository.git("config", "--add", "remote.origin.pushurl", "")
        repository.git("remote", "add", "two", b)
        repository.git("config", "--add", "remote.two.url", "")
        repository.git("config", "--add", "remote.two.url", c)

        val remotes = GitRemotes.read(repository.root)

        assertThat(listOf("origin", "two")).allSatisfy { name ->
            assertThat(GitRemotes.pushUrls(repository.root, name))
                .isEqualTo(pushedTo(name))
                .isEqualTo(lines("remote", "get-url", "--push", "--all", name))
            assertThat(remotes.named(lines("remote", "get-url", "--all", name).single())).isEqualTo(name)
        }
        assertThat(GitRemotes.pushUrls(repository.root, "origin")).containsExactly(a)
        assertThat(remotes.urls).containsExactlyInAnyOrder(a, c)
    }

    @Test
    fun `gives the push URLs of a remote of the directories remotes and branches of the Git directory`() {
        val (a, b) = listOf(bare("a.git"), bare("b.git"))
        Files.createDirectories(repository.root.resolve(".git/remotes"))
        Files.createDirectories(repository.root.resolve(".git/branches"))
        Files.writeString(repository.root.resolve(".git/remotes/x"), "URL: $a\n")
        Files.writeString(repository.root.resolve(".git/branches/y"), "$b\n")

        assertThat(listOf("x", "y")).allSatisfy { name ->
            assertThat(GitRemotes.pushUrls(repository.root, name))
                .isEqualTo(pushedTo(name))
                .isEqualTo(lines("remote", "get-url", "--push", "--all", name))
        }
        assertThat(GitRemotes.pushUrls(repository.root, "x")).containsExactly(a)
        assertThat(GitRemotes.read(repository.root).urls).isEmpty()
    }

    @Test
    fun `gives the push URL of a URL of the line after pushInsteadOf and insteadOf, as git push takes it`() {
        val (a, b, c) = listOf(bare("a.git"), bare("b.git"), bare("c.git"))
        repository.git("config", "url.$a.pushInsteadOf", "zz:")
        repository.git("config", "url.$b.insteadOf", "zz:")
        repository.git("config", "url.$c.insteadOf", "yy:")

        val urls = listOf("zz:", "yy:", c).associateWith { GitRemotes.pushUrls(repository.root, it) }

        assertThat(urls).allSatisfy { name, pushed -> assertThat(pushed).isEqualTo(pushedTo(name)) }
        assertThat(urls).containsEntry("zz:", listOf(a)).containsEntry("yy:", listOf(c))
        assertThat(lines("remote", "get-url", "--push", "--all", "zz:")).isEmpty()
    }

    @Test
    fun `gives a remote of the configuration with a filter of a partial clone, and nothing outside a repository`() {
        val a = bare("a.git")
        repository.git("remote", "add", "origin", a)
        repository.git("config", "remote.origin.partialclonefilter", "blob:none")
        val plain = Files.createDirectories(work.resolve("plain"))

        assertThat(GitRemotes.read(repository.root).named(a)).isEqualTo("origin")
        assertThat(GitRemotes.read(plain).urls).isEmpty()
        assertThat(GitRemotes.pushUrls(plain, "origin")).isNull()
    }
}

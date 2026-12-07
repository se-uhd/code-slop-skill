package de.seuhd.codeslop.cli.util

import de.seuhd.codeslop.cli.support.Repository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

/** The facts of Git of one decision of a hook: Each answer holds for the decision, and the next sees a change. */
class GitFactsTest {
    @TempDir
    lateinit var work: Path

    private val repository by lazy {
        Repository(work.resolve("repo")).apply {
            write("a.txt", "a\n")
            commit()
        }
    }

    @Test
    fun `finds the root and the common Git directory of a linked worktree and its main worktree`() {
        val linked = work.resolve("linked")
        repository.git("worktree", "add", "-q", linked.toString())
        val sub = Files.createDirectories(linked.resolve("src")).toRealPath()
        val facts = GitFacts()

        assertThat(facts.toplevel(sub)).isEqualTo(linked.toRealPath())
        assertThat(facts.commonDir(sub)).isEqualTo(repository.root.resolve(".git"))
        assertThat(facts.mainWorktree(sub)).isEqualTo(repository.root)
        assertThat(facts.location(repository.root.resolve(".git")).toplevel).isNull()
    }

    @Test
    fun `finds the root and the common Git directory with one call, and in a Git directory only the second`() {
        val sub = Files.createDirectories(repository.root.resolve("a/b"))
        val common = repository.root.resolve(".git")

        assertThat(GitFacts().location(sub)).isEqualTo(GitFacts.Location(repository.root, common))
        assertThat(GitFacts().location(common)).isEqualTo(GitFacts.Location(null, common))
        assertThat(GitFacts().location(Files.createDirectories(work.resolve("plain"))))
            .isEqualTo(GitFacts.Location(null, null))
    }

    @Test
    fun `gives the root of a worktree the location that it found for a directory of the worktree`() {
        val sub = Files.createDirectories(repository.root.resolve("src"))
        val facts = GitFacts()
        val location = facts.location(sub)
        Files.move(repository.root.resolve(".git"), work.resolve("moved.git"))

        assertThat(facts.location(repository.root)).isEqualTo(location)
        assertThat(GitFacts().location(repository.root)).isEqualTo(GitFacts.Location(null, null))
    }

    @Test
    fun `keeps the answers of Git for one decision, and a new decision sees each change`() {
        val plain = Files.createDirectories(work.resolve("plain"))
        val facts = GitFacts()
        val answers =
            listOf(facts.config(repository.root).get("test.key"), facts.hooksDir(plain), facts.commonDir(plain))
        val remotes = facts.remotes(repository.root).urls to facts.pushUrls(repository.root, "origin")
        repository.git("config", "test.key", "changed")
        repository.git("remote", "add", "origin", "/srv/origin.git")
        Repository(plain)

        val again = listOf(facts.config(repository.root).get("test.key"), facts.hooksDir(plain), facts.commonDir(plain))
        val next = GitFacts()

        assertThat(answers).containsOnlyNulls()
        assertThat(again).containsOnlyNulls()
        assertThat(facts.remotes(repository.root).urls to facts.pushUrls(repository.root, "origin"))
            .isEqualTo(remotes)
            .isEqualTo(emptyList<String>() to listOf("origin"))
        assertThat(next.config(repository.root).get("test.key")).isEqualTo("changed")
        assertThat(next.hooksDir(plain)).isEqualTo(plain.toRealPath().resolve(".git/hooks").toString())
        assertThat(next.commonDir(plain)).isEqualTo(plain.toRealPath().resolve(".git"))
        assertThat(next.remotes(repository.root).urls).containsExactly("/srv/origin.git")
        assertThat(next.pushUrls(repository.root, "origin")).containsExactly("/srv/origin.git")
    }
}

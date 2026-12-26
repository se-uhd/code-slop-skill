package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.support.finish
import de.seuhd.codeslop.cli.support.isolatedGit
import de.seuhd.codeslop.cli.support.withProcessStarts
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

/** The commits and trees that the review records and the push check read from Git (ADR 009). */
class TreesTest {
    @TempDir
    lateinit var work: Path

    private val reviews by lazy { Reviews(work) }
    private val git get() = reviews.repository

    @Test
    fun `takes the empty tree of the object format of the repository, such as SHA-256`() {
        val dir = Files.createDirectories(work.resolve("sha256"))
        val init = isolatedGit(dir, listOf("init", "-q", "--object-format=sha256", "-b", "main")).finish(TIMEOUT)
        check(init.code == 0) { init.error }
        val repository = Repository(dir)
        repository.git("commit", "-q", "--allow-empty", "--no-verify", "-m", "chore: start\n\n- Start it empty")

        val trees = Trees(repository.root)

        assertThat(trees.emptyTree).hasSize(SHA256_LENGTH).isEqualTo(repository.git("rev-parse", "HEAD^{tree}"))
    }

    @Test
    fun `determines whether a commit is an ancestor of another, and not the reverse`() {
        val base = reviews.head()
        val head = reviews.commit("src/app.sh", "echo two\n")

        val trees = Trees(reviews.root)

        assertThat(trees.isAncestor(base, head)).isTrue()
        assertThat(trees.isAncestor(head, base)).isFalse()
    }

    @Test
    fun `matches a tree that adds untracked files with their content, and not one that changes a reviewed file`() {
        val reviewed = reviews.tree(reviews.head())
        val added = reviews.commit("src/new.sh", "echo new\n")
        val untracked = mapOf("src/new.sh" to git.git("rev-parse", "$added:src/new.sh"))
        val changed = reviews.commit("src/app.sh", "echo changed\n")

        val trees = Trees(reviews.root)

        assertThat(trees.matchesWithout(reviewed, reviews.tree(added), untracked)).isTrue()
        assertThat(trees.matchesWithout(reviewed, reviews.tree(changed), untracked)).isFalse()
        assertThat(trees.matchesWithout(reviewed, reviews.tree(added), emptyMap())).isFalse()
    }

    @Test
    fun `reads the tree, the parents, and the subject of many commits at once, as of each commit alone`() {
        val first = reviews.head()
        val second = reviews.commit("src/app.sh", "echo two\n")
        val tree = reviews.tree(second)
        val merge = git.git("commit-tree", tree, "-p", first, "-p", second, "-m", "merge: join\r them")
        git.git("reset", "-q", "--soft", merge)
        git.git("commit", "-q", "--allow-empty", "--allow-empty-message", "--no-verify", "-m", "")
        val commits = listOf(first, merge, reviews.head())

        val loaded = Trees(reviews.root)
        val [read, processes] =
            withProcessStarts {
                loaded.load(commits)
                commits.map { Triple(loaded.tree(it), loaded.parents(it), loaded.subject(it)) }
            }
        val alone = Trees(reviews.root)

        assertThat(processes).hasSizeLessThan(commits.size)
        assertThat(read).isEqualTo(commits.map { Triple(alone.tree(it), alone.parents(it), alone.subject(it)) })
        assertThat(read.map { [_, parents, subject] -> parents.size to subject })
            .containsExactly(0 to "chore: start", 2 to "merge: join\r them", 1 to "")
    }

    private companion object {
        const val SHA256_LENGTH = 64
        const val TIMEOUT = 60L
    }
}

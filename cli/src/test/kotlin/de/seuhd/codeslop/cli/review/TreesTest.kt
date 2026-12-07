package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.support.isolatedGit
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

/** The commits and the trees that the review records and the check of a push read from Git (ADR 016). */
class TreesTest {
    @TempDir
    lateinit var work: Path

    private val reviews by lazy { Reviews(work) }
    private val git get() = reviews.repository

    @Test
    fun `takes the empty tree of the object format of the repository, such as SHA-256`() {
        val dir = Files.createDirectories(work.resolve("sha256"))
        val init = isolatedGit(dir, listOf("init", "-q", "--object-format=sha256", "-b", "main")).start()
        check(init.waitFor() == 0)
        val repository = Repository(dir)
        repository.git("commit", "-q", "--allow-empty", "--no-verify", "-m", "chore: start\n\n- Start it empty")

        val trees = Trees(repository.root)

        assertThat(trees.emptyTree).hasSize(SHA256_LENGTH).isEqualTo(repository.git("rev-parse", "HEAD^{tree}"))
    }

    @Test
    fun `tells whether a commit is an ancestor of another, and not the reverse`() {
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
    fun `gives the parents, the trees, the commits, and the subjects of many commits`() {
        val base = reviews.head()
        val head = reviews.commit("src/app.sh", "echo two\n", message = "feat: say two")
        val trees = Trees(reviews.root)

        trees.load(listOf(head, base, "HEAD", trees.emptyTree))
        val commits = trees.commits(listOf("HEAD", "refs/heads/missing"))
        val subjects = trees.subjects(listOf(head, "HEAD^"))

        assertThat(
            listOf(head, base, "HEAD").map(trees::parents)
        ).containsExactly(listOf(base), emptyList(), listOf(base))
        assertThat(listOf(head, trees.emptyTree).map(trees::tree)).containsExactly(reviews.tree(head), trees.emptyTree)
        assertThat(commits).isEqualTo(mapOf("HEAD" to head, "refs/heads/missing" to null))
        assertThat(subjects).isEqualTo(mapOf(head to "feat: say two", "HEAD^" to "chore: start"))
        assertThat(trees.subjects(emptyList())).isEmpty()
    }

    @Test
    fun `keeps the parents and the tree of a commit that it read, also after Git removed the commit`() {
        val first = reviews.commit("src/app.sh", "echo two\n")
        val second = reviews.commit("src/app.sh", "echo three\n")
        val loaded = Trees(reviews.root).apply { load(listOf(second)) }
        val asked = Trees(reviews.root).apply { parents(first) }
        val tree = reviews.tree(second)
        git.git("reset", "-q", "--hard", "HEAD~2")
        git.git("reflog", "expire", "--expire=now", "--all")
        git.git("gc", "-q", "--prune=now")

        assertThat(loaded.parents(second)).containsExactly(first)
        assertThat(loaded.tree(second)).isEqualTo(tree)
        assertThat(asked.parents(first)).hasSize(1)
        assertThat(Trees(reviews.root).parents(second)).isEmpty()
    }

    private companion object {
        const val SHA256_LENGTH = 64
    }
}

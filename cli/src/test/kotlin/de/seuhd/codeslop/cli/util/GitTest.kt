package de.seuhd.codeslop.cli.util

import de.seuhd.codeslop.cli.support.Repository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.entry
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class GitTest {
    @TempDir
    lateinit var work: Path

    private val repository by lazy { Repository(work) }

    private val quoted = listOf("src/ÄpfelTest.kt", "src/Quote\"Test.kt", "src/Back\\slashTest.kt", "src/Tab\tTest.kt")

    @Test
    fun `lists the paths of a command with -z with the names that Git quotes`() {
        quoted.forEach { repository.write(it, "x\n") }
        repository.commit()

        assertThat(Git.paths(repository.root, "ls-files", "-z")).containsExactlyInAnyOrderElementsOf(quoted)
    }

    @Test
    fun `names the ignored paths among many in one call, also those that Git quotes`() {
        repository.write(".gitignore", "*.log\n")
        repository.write("tracked.log", "x\n")
        repository.git("add", "-f", "tracked.log")

        val ignored =
            Git.ignored(
                repository.root,
                listOf("a.txt", "b.log", "\u00c4pfel.log", "tracked.log", "Tab\t.log")
            )

        assertThat(ignored).containsExactlyInAnyOrder("b.log", "\u00c4pfel.log", "Tab\t.log")
        assertThat(Git.ignored(repository.root, listOf("a.txt"))).isEmpty()
    }

    @Test
    fun `reads a path with an asterisk, a question mark, a bracket, and a leading colon as itself`() {
        listOf(":a*?[b.txt", "a1x[b.txt", "ab.txt").forEach { repository.write(it, "x\n") }
        repository.commit()

        assertThat(Git.paths(repository.root, "ls-files", "-z", "--", ":a*?[b.txt")).containsExactly(":a*?[b.txt")
        assertThat(Git.paths(repository.root, "ls-files", "-z", "--", "a*")).isEmpty()
    }

    @Test
    fun `names the ignored paths with glob characters or a leading colon as themselves, and never a tracked one`() {
        repository.write("ab", "tracked\n")
        repository.write("t.ign", "tracked\n")
        repository.commit()
        repository.write(".gitignore", ":ign\na\\*\nq\\?\\[\n*.ign\n")

        val ignored = Git.ignored(repository.root, listOf(":ign", "a*", "ab", "q?[", "t.ign", "u.ign", "v.txt"))

        assertThat(ignored).containsExactlyInAnyOrder(":ign", "a*", "q?[", "u.ign")
    }

    @Test
    fun `names the rule that ignores each path, and no path of a negated rule, a tracked path, or an empty list`() {
        repository.write("tracked/a.txt", "x\n")
        repository.commit()
        repository.write(".gitignore", "# local files\n*.log\n!keep.log\ntracked/\n")
        val paths = listOf("a.log", "keep.log", "tracked/a.txt", "src/b.kt")

        val rules = Git.ignoreRules(repository.root, paths)

        assertThat(rules).containsExactly(entry("a.log", ".gitignore:2: *.log"))
        assertThat(Git.ignoreRules(repository.root, emptyList())).isEmpty()
    }

    @Test
    fun `gives the exit code of a command that ends before it reads its input`() {
        val output = Git.exec(repository.root, listOf("no-such-command"), input = "x".repeat(10_000_000))

        assertThat(output?.code).isEqualTo(1)
    }
}

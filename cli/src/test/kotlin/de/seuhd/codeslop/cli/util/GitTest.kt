package de.seuhd.codeslop.cli.util

import de.seuhd.codeslop.cli.support.Repository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.entry
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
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
            Git.ignoreRules(
                repository.root,
                listOf("a.txt", "b.log", "\u00c4pfel.log", "tracked.log", "Tab\t.log")
            )

        assertThat(ignored.keys).containsExactlyInAnyOrder("b.log", "\u00c4pfel.log", "Tab\t.log")
        assertThat(Git.ignoreRules(repository.root, listOf("a.txt"))).isEmpty()
    }

    @Test
    fun `reads a path with an asterisk, a question mark, a bracket, and a leading colon as itself`() {
        listOf(":a*?[b.txt", "a1x[b.txt", "ab.txt").forEach { repository.write(it, "x\n") }
        repository.commit()

        assertThat(Git.paths(repository.root, "ls-files", "-z", "--", ":a*?[b.txt")).containsExactly(":a*?[b.txt")
        assertThat(Git.paths(repository.root, "ls-files", "-z", "--", "a*")).isEmpty()
    }

    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun `names the ignored paths with glob characters or a leading colon as themselves, and never a tracked one`(
        sparse: Boolean
    ) {
        repository.write("ab", "tracked\n")
        repository.write("t.ign", "tracked\n")
        repository.write("t[1].ign", "tracked\n")
        repository.commit()
        if (sparse) repository.git("sparse-checkout", "set", "--no-cone", "/*")
        repository.write(".gitignore", ":ign\na\\*\na\\?\na\\[b]\na\\\\b\n*.ign\n")

        val paths = listOf(":ign", "a*", "a?", "a[b]", "a\\b", "ab", "t.ign", "t[1].ign", "u.ign", "v.txt")
        val ignored = Git.ignoreRules(repository.root, paths)

        assertThat(ignored.keys).containsExactlyInAnyOrder(":ign", "a*", "a?", "a[b]", "a\\b", "u.ign")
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
    fun `names the rule of an ignore file that a sparse checkout leaves out`() {
        repository.write(".gitignore", "*.log\nlib/\n")
        repository.write("src/a.txt", "a\n")
        repository.write("other/.gitignore", "build/\n!keep.log\n!lib/\n")
        repository.commit()
        repository.git("sparse-checkout", "set", "src")
        val paths = listOf("other/build/out.txt", "other/keep.log", "other/lib/a.txt", "other/b.log", "other/b.txt")

        val rules = Git.ignoreRules(repository.root, paths)

        assertThat(rules).containsOnly(
            entry("other/build/out.txt", "other/.gitignore:1: build/"),
            entry("other/b.log", ".gitignore:1: *.log")
        )
        assertThat(Git.ignoreRules(repository.root, listOf("other/lib/a.txt"))).isEmpty()
    }

    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun `names an ignored path beside a path in a submodule`(sparse: Boolean) {
        repository.write(".gitignore", "*.log\n")
        repository.commit()
        val commit = checkNotNull(Git.run(repository.root, "rev-parse", "HEAD"))
        repository.git("update-index", "--add", "--cacheinfo", "160000,$commit,module")
        if (sparse) repository.git("sparse-checkout", "set", "--no-cone", "/*")

        assertThat(Git.ignoreRules(repository.root, listOf("module/a.txt", "a.log"))).containsOnlyKeys("a.log")
    }

    @Test
    fun `gives the exit code of a command that ends before it reads its input`() {
        val output = Git.exec(repository.root, listOf("no-such-command"), input = ByteArray(10_000_000))

        assertThat(output?.code).isEqualTo(1)
    }
}

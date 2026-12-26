package de.seuhd.codeslop.cli.config

import de.seuhd.codeslop.cli.Cli
import de.seuhd.codeslop.cli.Terminal
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.support.OutputRows
import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.util.Git
import de.seuhd.codeslop.cli.util.UnsafePathException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path

class ConfigLinkTest {
    @TempDir
    lateinit var work: Path

    private val repository by lazy { Repository(work.resolve("repo")) }
    private val outside by lazy {
        Files.createDirectories(work.resolve("outside")).resolve("code-slop.toml").also {
            Files.writeString(it, "[tests]\nbaseline = \"baseline.csv\"\n")
        }
    }

    @Test
    fun `a configuration that links out of the repository is refused`() {
        Files.createSymbolicLink(repository.root.resolve("code-slop.toml"), outside)

        assertThatThrownBy { Config.load(repository.root) }
            .isInstanceOf(UnsafePathException::class.java)
            .hasMessageContaining("code-slop.toml")
    }

    @Test
    fun `a configuration that links to a file of the repository is read`() {
        repository.write("config/shared.toml", "[tests]\nbaseline = \"shared.csv\"\n")
        Files.createSymbolicLink(
            repository.root.resolve("code-slop.toml"),
            repository.root.resolve("config/shared.toml")
        )

        assertThat(Config.load(repository.root).string("tests.baseline")).isEqualTo("shared.csv")
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "check-markdown",
            "check-comments",
            "scan-tests",
            "update-baseline",
            "check-baseline HEAD",
            "install-vendored-copy",
            "check-vendored-copy",
            "suggest-tools"
        ]
    )
    fun `each command fails when the configuration that it reads on disk links out of the repository`(command: String) {
        Files.createSymbolicLink(repository.root.resolve("code-slop.toml"), outside)
        val args = command.split(' ')

        val [code, err] = run(*args.toTypedArray(), "--root", repository.root.toString())

        assertThat(code).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(OutputRows.placesAndKinds(err)).containsExactly("code-slop ${args.first()}" to "unsafe-path")
    }

    @Test
    fun `the hook reads a committed link only to a file of the same commit`() {
        repository.write("config/shared.toml", "[hook]\nstop-blocks = 7\n")
        Files.createSymbolicLink(repository.root.resolve("code-slop.toml"), Path.of("config/shared.toml"))
        repository.commit()
        val inside = Config.committed(repository.root).int("hook.stop-blocks")
        Files.delete(repository.root.resolve("code-slop.toml"))
        Files.createSymbolicLink(repository.root.resolve("code-slop.toml"), outside)
        repository.commit()

        assertThat(inside).isEqualTo(7)
        assertThat(Config.committed(repository.root)).isEqualTo(Config.EMPTY)
    }

    @Test
    fun `the hook reads the first of two committed configuration files, and the guard compares with each`() {
        repository.write("code-slop.toml", "[hook]\nstop-blocks = 1\n")
        repository.write("config/code-slop.toml", "[hook]\nstop-blocks = 2\nx = [\n")
        repository.commit()

        assertThat(Config.committed(repository.root).int("hook.stop-blocks")).isEqualTo(1)
        assertThat(Config.committedFiles(repository.root, "HEAD").map { it.values })
            .containsExactly(mapOf("hook" to mapOf("stop-blocks" to 1L)), emptyMap())
    }

    @Test
    fun `reads the committed files with each Git call through a runner, and none where Git cannot read one`() {
        val root = repository.root
        val git = { args: List<String> -> Git.exec(root, args) }
        repository.write("config/shared.toml", "[hook]\nstop-blocks = 7\n")
        repository.write("config/code-slop.toml", "[hook]\nstop-blocks = 2\n")
        Files.createSymbolicLink(root.resolve("code-slop.toml"), Path.of("config/shared.toml"))
        repository.commit()
        val linked = Config.committedTexts(root, "HEAD", git)
        val blobs = Config.committedTexts(root, "HEAD", { if (it.first() == "cat-file") null else git(it) })
        val trees = Config.committedTexts(root, "HEAD", { if (it.first() == "ls-tree") null else git(it) })
        Files.delete(root.resolve("code-slop.toml"))
        Files.createSymbolicLink(root.resolve("code-slop.toml"), Path.of("config/missing.toml"))
        repository.commit()

        assertThat(linked?.map { [name, text] -> Config.parse(root, name, text.orEmpty()).int("hook.stop-blocks") })
            .containsExactly(7, 2)
        assertThat(listOf(blobs, trees)).containsOnlyNulls()
        assertThat(Config.committedTexts(root, "HEAD", git, count = 1)).containsExactly("code-slop.toml" to null)
        assertThat(Config.committed(root)).isEqualTo(Config.EMPTY)
        assertThat(Config.committedTexts(root, "refs/heads/none", git)).isEmpty()
    }

    @Test
    fun `reads a commit as unreadable when rev-parse fails with another code than 1, and a file that is not TOML`() {
        val root = repository.root
        repository.write("code-slop.toml", "[review\n")
        repository.commit()
        val failing = { args: List<String> ->
            if (args.first() == "rev-parse") Git.Output(128, ByteArray(0)) else Git.exec(root, args)
        }

        val unread = Config.committedTexts(root, "HEAD", failing)
        val committed = Config.committed(root, "HEAD", failing)

        assertThat(unread).isNull()
        assertThat(committed).isSameAs(Config.UNREADABLE)
        assertThat(Config.committed(root)).isSameAs(Config.INVALID)
        assertThat(Config.committed(root, "refs/heads/none")).isSameAs(Config.EMPTY)
    }

    private fun run(vararg args: String): Pair<Int, String> {
        val err = ByteArrayOutputStream()
        val terminal =
            Terminal(
                PrintStream(ByteArrayOutputStream()),
                PrintStream(err),
                work,
                ByteArrayInputStream(ByteArray(0))
            )
        return Cli(terminal).run(args.toList()) to err.toString()
    }
}

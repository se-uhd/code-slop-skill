package de.seuhd.codeslop.cli.config

import de.seuhd.codeslop.cli.Cli
import de.seuhd.codeslop.cli.Terminal
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.util.UnsafePathException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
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
            Files.writeString(it, "[tests]\nbaseline = \"baseline.tsv\"\n")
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
        repository.write("config/shared.toml", "[tests]\nbaseline = \"shared.tsv\"\n")
        Files.createSymbolicLink(
            repository.root.resolve("code-slop.toml"),
            repository.root.resolve("config/shared.toml")
        )

        assertThat(Config.load(repository.root).string("tests.baseline")).isEqualTo("shared.tsv")
    }

    @Test
    fun `each command fails on a configuration that links out of the repository`() {
        Files.createSymbolicLink(repository.root.resolve("code-slop.toml"), outside)
        val root = repository.root.toString()

        assertThat(run("check-commit", "--root", root, "--range", "HEAD")).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(run("check-markdown", "--root", root)).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(run("scan-tests", "--root", root)).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(run("vendor", "--check", "--root", root)).isEqualTo(CheckResult.EXIT_FAILURE)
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
        repository.write(".claude/code-slop/code-slop.toml", "[hook]\nstop-blocks = 2\nx = [\n")
        repository.commit()

        assertThat(Config.committed(repository.root).int("hook.stop-blocks")).isEqualTo(1)
        assertThat(Config.committedFiles(repository.root, "HEAD").map { it.values })
            .containsExactly(mapOf("hook" to mapOf("stop-blocks" to 1L)), emptyMap())
    }

    @Test
    fun `the hook reads no configuration from a submodule in the place of the file`() {
        repository.write("a.txt", "a\n")
        repository.commit()
        repository.git("update-index", "--add", "--cacheinfo", "160000,${"1".repeat(SHA1_LENGTH)},code-slop.toml")
        repository.git("commit", "-q", "--no-verify", "-m", "test: add a submodule\n\n- Add the submodule")

        assertThat(Config.committedFiles(repository.root, "HEAD")).isEmpty()
        assertThat(Config.committedFile(repository.root)).isNull()
        assertThat(Config.committed(repository.root)).isEqualTo(Config.EMPTY)
    }

    private fun run(
        vararg args: String,
        input: String = ""
    ): Int {
        val terminal =
            Terminal(
                PrintStream(ByteArrayOutputStream()),
                PrintStream(ByteArrayOutputStream()),
                work,
                ByteArrayInputStream(input.toByteArray())
            )
        return Cli(terminal).run(args.toList())
    }

    private companion object {
        const val SHA1_LENGTH = 40
    }
}

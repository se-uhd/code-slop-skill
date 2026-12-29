package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.shell.ShellLanguage
import de.seuhd.codeslop.cli.lang.shell.ShellTree
import de.seuhd.codeslop.cli.lang.shell.Shfmt
import de.seuhd.codeslop.cli.support.OutputRows
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class UnreadShellFilesTest {
    @TempDir
    lateinit var work: Path

    private fun trees(
        text: String,
        executable: String = Shfmt.EXECUTABLE
    ): Map<String, ShellTree> =
        listOf("tests/a.bats", "tests/b.bats").associateWith { path ->
            ShellTree.of(SourceFile(path, ShellLanguage(), text), executable)
        }

    private fun List<String>.rows() = OutputRows.placesAndKinds(joinToString("\n"))

    @Test
    fun `gives one row when shfmt is missing, and a row of each file when its run fails`() {
        val shfmt = Files.writeString(work.resolve("shfmt"), "#!/bin/sh\nexit 3\n")
        shfmt.toFile().setExecutable(true)
        val missing = trees("run a\n", "shfmt-that-is-missing")
        val failed = trees("run a\n", shfmt.toString())

        assertThat(UnreadShellFiles.failed(missing).rows()).containsExactly("tests/a.bats" to KIND)
        assertThat(UnreadShellFiles.failed(failed).rows())
            .containsExactly("tests/a.bats" to KIND, "tests/b.bats" to KIND)
        assertThat(UnreadShellFiles.unparsed(missing) + UnreadShellFiles.unparsed(failed)).isEmpty()
    }

    @Test
    fun `gives a row of each file that shfmt cannot parse apart from the failures of shfmt`() {
        val unparsed = trees("echo \"open\n")

        assertThat(UnreadShellFiles.unparsed(unparsed).rows())
            .containsExactly("tests/a.bats" to KIND, "tests/b.bats" to KIND)
        assertThat(UnreadShellFiles.failed(unparsed)).isEmpty()
    }

    @Test
    fun `gives no row of a file with a syntax tree`() {
        val trees = trees("run a\n")

        assertThat(UnreadShellFiles.failed(trees) + UnreadShellFiles.unparsed(trees)).isEmpty()
    }

    private companion object {
        const val KIND = "unread-shell-file"
    }
}

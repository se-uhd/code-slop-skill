package de.seuhd.codeslop.cli

import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.support.finish
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

/**
 * `scripts/lint-markdown-files.sh` in a copy of its folders, with stubs of `mise`, markdownlint-cli2, and Vale. The
 * stub of Vale records its arguments, so the test needs neither Node nor Vale.
 */
class LintMarkdownFilesScriptTest {
    @TempDir
    lateinit var work: Path

    private val checkout: Path = Path.of(System.getProperty("user.dir")).parent

    private fun stub(
        file: Path,
        text: String
    ) {
        Files.createDirectories(file.parent)
        Files.writeString(file, "#!/bin/sh\n$text")
        file.toFile().setExecutable(true)
    }

    @Test
    fun `hands Vale the existing Markdown files, also after a deletion or a rename that Git has not staged`() {
        val repository = Repository(work.resolve("repo"))
        val script = checkout.resolve("scripts/lint-markdown-files.sh")
        repository.write("scripts/lint-markdown-files.sh", Files.readString(script))
        repository.write("config/markdownlint/package-lock.json", "{}\n")
        repository.write("config/markdownlint/node_modules/.installed-lock.json", "{}\n")
        stub(repository.root.resolve("config/markdownlint/node_modules/.bin/markdownlint-cli2"), "exit 0\n")
        repository.write(".gitignore", "node_modules/\nignored.md\n")
        listOf("kept.md", "deleted.md", "old name.md", "cli/src/test/resources/data.md").forEach {
            repository.write(it, "# Title\n")
        }
        repository.commit()
        Files.delete(repository.root.resolve("deleted.md"))
        Files.move(repository.root.resolve("old name.md"), repository.root.resolve("new name.md"))
        repository.write("ignored.md", "# Ignored\n")
        val bin = work.resolve("bin")
        val arguments = work.resolve("arguments")
        stub(bin.resolve("mise"), "[ \"\$1\" = exec ] && shift\n[ \"\$1\" = -- ] && shift\nexec \"\$@\"\n")
        stub(bin.resolve("vale"), "printf '%s\\n' \"\$@\" >> '$arguments'\n")

        val ended =
            ProcessBuilder("sh", repository.root.resolve("scripts/lint-markdown-files.sh").toString())
                .apply {
                    environment().clear()
                    environment()["PATH"] = "$bin:/usr/bin:/bin"
                    environment()["HOME"] = work.toString()
                    environment()["GIT_CONFIG_GLOBAL"] = "/dev/null"
                    environment()["GIT_CONFIG_NOSYSTEM"] = "1"
                }.finish(TIMEOUT_SECONDS)

        assertThat(ended.code).describedAs(ended.error).isZero()
        assertThat(Files.readAllLines(arguments)).containsExactlyInAnyOrder("--output=line", "kept.md", "new name.md")
    }

    private companion object {
        const val TIMEOUT_SECONDS = 60L
    }
}

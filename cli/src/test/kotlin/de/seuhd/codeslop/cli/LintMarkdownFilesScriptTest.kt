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
 * stubs of markdownlint-cli2 and Vale record their arguments, so the test needs neither Node nor Vale.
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

    private fun install(root: Path) {
        val script = root.resolve("scripts/lint-markdown-files.sh")
        val lint = root.resolve("config/markdownlint")
        Files.createDirectories(script.parent)
        Files.writeString(script, Files.readString(checkout.resolve("scripts/lint-markdown-files.sh")))
        Files.createDirectories(lint.resolve("node_modules"))
        Files.writeString(lint.resolve("package-lock.json"), "{}\n")
        Files.writeString(lint.resolve("node_modules/.installed-lock.json"), "{}\n")
        stub(
            lint.resolve("node_modules/.bin/markdownlint-cli2"),
            "printf '%s\\n' \"\$@\" >> '${work.resolve(LINTED)}'\n"
        )
        stub(work.resolve("bin/mise"), "[ \"\$1\" = exec ] && shift\n[ \"\$1\" = -- ] && shift\nexec \"\$@\"\n")
        stub(work.resolve("bin/vale"), "printf '%s\\n' \"\$@\" >> '${work.resolve(CHECKED)}'\n")
    }

    private fun lint(root: Path) =
        ProcessBuilder("sh", root.resolve("scripts/lint-markdown-files.sh").toString())
            .apply {
                environment().clear()
                environment()["PATH"] = "${work.resolve("bin")}:/usr/bin:/bin"
                environment()["HOME"] = work.toString()
                environment()["GIT_CONFIG_GLOBAL"] = "/dev/null"
                environment()["GIT_CONFIG_NOSYSTEM"] = "1"
                environment()["GIT_CEILING_DIRECTORIES"] = work.toString()
            }.finish(TIMEOUT_SECONDS)

    @Test
    fun `hands both linters the existing Markdown files that Git lists, also after a deletion or a rename`() {
        val repository = Repository(work.resolve("repo"))
        install(repository.root)
        repository.write(".gitignore", "node_modules/\nignored.md\n")
        listOf("kept.md", "deleted.md", "old name.md", "cli/src/test/resources/data.md", "docs/catalog/rule.md")
            .forEach { repository.write(it, "# Title\n") }
        repository.commit()
        Files.delete(repository.root.resolve("deleted.md"))
        Files.move(repository.root.resolve("old name.md"), repository.root.resolve("new name.md"))
        repository.write("ignored.md", "# Ignored\n")
        Files.createDirectories(repository.root.resolve(".git/info"))
        Files.writeString(repository.root.resolve(".git/info/exclude"), "local/\n")
        repository.write("local/notes.md", "# Notes\n")

        val ended = lint(repository.root)

        assertThat(ended.code).describedAs(ended.error).isZero()
        assertThat(Files.readAllLines(work.resolve(LINTED)))
            .containsExactlyInAnyOrder("--no-globs", ":kept.md", ":new name.md", ":docs/catalog/rule.md")
        assertThat(Files.readAllLines(work.resolve(CHECKED)))
            .containsExactlyInAnyOrder("--output=line", "kept.md", "new name.md", "docs/catalog/rule.md")
    }

    @Test
    fun `stops with an error and runs no linter when Git cannot list the files`() {
        val root = work.resolve("plain")
        install(root)
        Files.writeString(root.resolve("page.md"), "# Title\n")

        val ended = lint(root)

        assertThat(ended.code).isNotZero()
        assertThat(work.resolve(LINTED)).doesNotExist()
        assertThat(work.resolve(CHECKED)).doesNotExist()
    }

    private companion object {
        const val TIMEOUT_SECONDS = 60L
        const val LINTED = "linted"
        const val CHECKED = "checked"
    }
}

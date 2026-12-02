package de.seuhd.codeslop.cli.check

import de.seuhd.codeslop.cli.checks.testing.GitRepository
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import de.seuhd.codeslop.cli.util.Glob
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

/** `CheckedFiles` chooses the files of the checks of comments, of messages, and of the writing rules. */
class CheckedFilesTest {
    @TempDir
    lateinit var dir: Path

    private fun config(toml: String) = Config(Toml.parse(toml))

    @Test
    fun `leaves out the copies of vendor, test data, generated files, and the files of the writing exclusions`() {
        val files =
            CheckedFiles(
                dir,
                config(
                    "[vendor]\nlauncher = 'tools/hook.sh'\n" +
                        "[writing]\nexclude = [{ path = 'copy/**', reason = 'a copy of a text' }]\n"
                )
            )

        assertThat(
            listOf(
                ".claude/hooks/code-slop-hook.sh",
                ".claude/hooks/code-slop.sh",
                ".claude/code-slop/catalog/mutation/shell-sampler/mutation-run.sh",
                ".claude/skills/review-tests/SKILL.md",
                "tools/hook.sh",
                "web/fixtures/a.ts",
                "cli/src/test/resources/a.kt",
                "dist/app.js",
                "copy/a.kt"
            ).filter(files::reads)
        ).isEmpty()
        assertThat(listOf("bin/deploy.sh", "web/dist/app.js", ".claude/hooks/own.sh", "README.md").all(files::reads))
            .isTrue()
        assertThat(files.exclusions.map { it.path }).containsExactly("copy/**")
    }

    @Test
    fun `leaves out a generated script without an extension by the language that its shebang names`() {
        val files = CheckedFiles(dir, Config.EMPTY)
        for (path in listOf(".venv/bin/pip", "bin/pip", ".venv/bin/README")) {
            Files.createDirectories(dir.resolve(path).parent)
            Files.writeString(dir.resolve(path), if ("README" in path) "Read me.\n" else "#!/usr/bin/env python3\n")
        }

        assertThat(files.reads(".venv/bin/pip")).isFalse()
        assertThat(files.reads("bin/pip")).isTrue()
        assertThat(files.reads(".venv/bin/README")).isTrue()
    }

    @Test
    fun `chooses among the files that Git lists or among the requested files, with the globs of a check`() {
        val repository = GitRepository.init(dir.resolve("repo"))
        repository.write("bin/deploy.sh", "#!/bin/sh\n")
        repository.write("lib/common.sh", "#!/bin/sh\n")
        repository.write(".claude/hooks/code-slop-hook.sh", "#!/bin/sh\n")
        val files = CheckedFiles(repository.root, Config.EMPTY)
        val requested =
            listOf(
                repository.root.resolve("lib/common.sh"),
                Path.of("bin/./deploy.sh"),
                Path.of(".claude/hooks/code-slop-hook.sh")
            )

        assertThat(files.of(null)).containsExactly("bin/deploy.sh", "lib/common.sh")
        assertThat(files.of(null, listOf(Glob("lib/**")))).containsExactly("bin/deploy.sh")
        assertThat(files.of(requested)).containsExactly("bin/deploy.sh", "lib/common.sh")
        assertThat(files.of(requested, listOf(Glob("bin/**")))).containsExactly("lib/common.sh")
        assertThat(files.of(emptyList())).isEmpty()
    }
}

package de.seuhd.codeslop.cli.checks.comments

import de.seuhd.codeslop.cli.check.CheckRequest
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.CheckTarget
import de.seuhd.codeslop.cli.checks.CommentCheck
import de.seuhd.codeslop.cli.checks.testing.GitRepository
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/**
 * `short-doc-comment` applies the limits that a repository sets, because no default fits the doc comments of every
 * repository.
 */
class DocCommentLimitTest {
    @TempDir
    private lateinit var dir: Path

    private fun result(toml: String): CheckResult {
        val repository = GitRepository.init(dir.resolve("repo"))
        repository.write("src/a.ts", "/**\n * 1.\n * 2.\n * 3.\n * 4.\n * 5.\n * 6.\n */\nconst a = 1;\n")
        repository.write("p/p.go", "// Package p does a.\n// B.\n// C.\npackage p\n\n// F does a.\nfunc F() {}\n")
        return CommentCheck().check(
            CheckRequest(repository.root, Config(Toml.parse(toml)), CheckTarget.Files(emptyList()))
        )
    }

    private fun check(toml: String): List<String> = result(toml).violations.map { "${it.path}:${it.line}" }

    @Test
    fun `without a limit, a long doc comment passes, and with one it fails`() {
        assertThat(check(LANGUAGES)).isEmpty()
        assertThat(check(LANGUAGES + "max-doc-lines = 2\n")).containsExactly("p/p.go:1", "src/a.ts:1")
        assertThat(check(LANGUAGES + "max-doc-lines = 5\n")).containsExactly("src/a.ts:1")
        assertThat(check(LANGUAGES + "max-doc-lines = 6\n")).isEmpty()
    }

    @Test
    fun `a limit of the package comments alone leaves the other doc comments without a limit`() {
        assertThat(check(LANGUAGES + "max-package-lines = 2\n")).containsExactly("p/p.go:1")
    }

    @Test
    fun `a table that names short-doc-comment without a limit is a failure, and with a limit it is not`() {
        val named = result(LANGUAGES + "rules = [\"short-doc-comment\"]\n")
        val limited = result(LANGUAGES + "rules = [\"short-doc-comment\"]\nmax-package-lines = 2\n")

        assertThat(named.exitCode).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(named.failures.single()).contains("short-doc-comment", "max-doc-lines")
        assertThat(limited.violations.map { "${it.path}:${it.line}" }).containsExactly("p/p.go:1")
    }

    private companion object {
        const val LANGUAGES = "[comments]\nlanguages = [\"typescript\", \"go\"]\n"
    }
}

package de.seuhd.codeslop.cli.checks.comments

import de.seuhd.codeslop.cli.check.CheckRequest
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.CheckTarget
import de.seuhd.codeslop.cli.checks.CommentCheck
import de.seuhd.codeslop.cli.checks.testing.GitRepository
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import de.seuhd.codeslop.cli.support.InstallLayout
import de.seuhd.codeslop.cli.vendored.VendoredCopy
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

/** The files and the languages to which `check-comments` applies the comment rules of `[comments]`. */
class CommentScopeTest {
    @TempDir
    private lateinit var dir: Path

    private fun result(
        files: Map<String, String>,
        toml: String
    ): CheckResult {
        val repository = GitRepository.init(dir.resolve("repo"))
        files.forEach { (path, text) -> repository.write(path, text) }
        return CommentCheck().check(
            CheckRequest(repository.root, Config(Toml.parse(toml)), CheckTarget.Files(emptyList()))
        )
    }

    private fun check(
        files: Map<String, String>,
        toml: String
    ): List<String> =
        result(files, toml).issues.map {
            "${it.path}:${it.line} ${it.kind}"
        }

    @Test
    fun `the comment rules apply only to the languages of the comment table`() {
        val files =
            mapOf(
                "src/a.ts" to "// A plain comment.\nconst a = 1;\n",
                "p/p.go" to "package p\n\nfunc F() {\n\t// A plain comment.\n\tg()\n}\n"
            )

        val issues = check(files, "[comments]\nlanguages = [\"go\"]\n")

        assertThat(issues).containsExactly("p/p.go:4 comment-that-is-not-a-reference")
    }

    @Test
    fun `a glob of the exclude list of the comment table leaves the file out`() {
        val files =
            mapOf(
                "src/a.ts" to "// A plain comment.\nconst a = 1;\n",
                "vendor/b.ts" to "// A plain comment.\nconst b = 1;\n"
            )

        val issues = check(files, "$TYPESCRIPT\nexclude = [\"vendor/**\"]\n")

        assertThat(issues).containsExactly("src/a.ts:1 comment-that-is-not-a-reference")
    }

    @Test
    fun `the comment rules leave out the copies that install writes, the test data, and the generated files`() {
        val repository = GitRepository.init(dir.resolve("vendored"))
        repository.write("bin/deploy.sh", "#!/bin/sh\ntrue\n# Deploys the stack.\ntrue\n")
        repository.write("tests/fixtures/stub.sh", "#!/bin/sh\ntrue\n# Answers every call.\ntrue\n")
        repository.write("dist/app.js", "exports.a = 1\n// The build.\nexports.b = 2\n")
        val config =
            Config(
                Toml.parse(
                    "[comments]\nlanguages = [\"shell\", \"typescript\"]\n[install]\n" + InstallLayout.TOML
                )
            )
        VendoredCopy(repository.root, config, version = "2026-12").write()
        val copies = listOf(InstallLayout.WRAPPER_SCRIPT, "${InstallLayout.PLUGIN_DIR}/hooks/pre-push")

        val all = CommentCheck().check(CheckRequest(repository.root, config, CheckTarget.Files(emptyList())))
        val edited =
            CommentCheck().check(
                CheckRequest(repository.root, config, CheckTarget.Files(copies.map(Path::of)))
            )

        assertThat(copies.map { repository.root.resolve(it) }).allMatch { Files.isRegularFile(it) }
        assertThat(all.issues.map { it.path }.distinct()).containsExactly("bin/deploy.sh")
        assertThat(edited.issues).isEmpty()
    }

    @Test
    fun `a glob of the exclude list of the comment table leaves out a requested file as well`() {
        val repository = GitRepository.init(dir.resolve("requested"))
        repository.write("vendor/b.ts", "// A plain comment.\nconst b = 1;\n")
        val config = Config(Toml.parse("$TYPESCRIPT\nexclude = [\"vendor/**\"]\n"))

        val result =
            CommentCheck().check(
                CheckRequest(repository.root, config, CheckTarget.Files(listOf(Path.of("vendor/b.ts"))))
            )

        assertThat(result.issues).isEmpty()
    }

    @Test
    fun `without the languages of the comment table, the check reports this without a place`() {
        val result = result(mapOf("src/a.ts" to "// A plain comment.\nconst a = 1;\n"), "")

        assertThat(result.issues).isEmpty()
        assertThat(result.notes.single()).startsWith("[nothing-to-check] ")
    }

    @Test
    fun `without the languages of the comment table, the note names the configuration file that it read`() {
        val repository = GitRepository.init(dir.resolve("configured"))
        repository.write("config/code-slop.toml", "[comments]\nexclude = [\"vendor/**\"]\n")

        val result =
            CommentCheck().check(
                CheckRequest(repository.root, Config.load(repository.root), CheckTarget.Files(emptyList()))
            )

        assertThat(result.notes.single()).startsWith("config/code-slop.toml: [nothing-to-check] ")
    }

    private companion object {
        const val TYPESCRIPT = "[comments]\nlanguages = [\"typescript\"]"
    }
}

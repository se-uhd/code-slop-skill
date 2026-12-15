package de.seuhd.codeslop.cli.checks.comments

import de.seuhd.codeslop.cli.check.CheckRequest
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.CheckTarget
import de.seuhd.codeslop.cli.checks.CommentCheck
import de.seuhd.codeslop.cli.checks.testing.GitRepository
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import de.seuhd.codeslop.cli.vendor.Vendor
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

/** The rules that `check-comments` applies: the comment rules of `[comments]` and the writing rules of `[writing]`. */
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
        result(files, toml).violations.map {
            "${it.path}:${it.line} ${RULE.find(it.message)?.groupValues?.get(1) ?: "-"}"
        }

    @Test
    fun `the writing rules of comments apply without the comment table, in every language with a profile`() {
        val files =
            mapOf(
                "src/a.ts" to "// The cache — the copy.\n// A plain comment.\nconst a = 1;\n",
                "p/p.go" to "package p\n\nfunc F() {\n\t// The cache — the copy.\n\tg()\n}\n",
                "bin/run" to "#!/usr/bin/env python3\n# The cache — the copy.\nx = 1\n",
                "src/A.kt" to "// The cache — the copy.\nval a = 1\n"
            )

        val violations = check(files, WRITING)

        assertThat(
            violations
        ).containsExactly(
            "bin/run:2 no-typographic-characters",
            "p/p.go:4 no-typographic-characters",
            "src/A.kt:1 no-typographic-characters",
            "src/a.ts:1 no-typographic-characters"
        )
    }

    @Test
    fun `the comment rules apply only to the languages of the comment table, and the writing rules to every one`() {
        val files =
            mapOf(
                "src/a.ts" to "// The cache — the copy.\nconst a = 1;\n",
                "p/p.go" to "package p\n\nfunc F() {\n\t// A plain comment.\n\tg()\n}\n"
            )

        val violations = check(files, "[comments]\nlanguages = [\"go\"]\n$WRITING")

        assertThat(violations).containsExactly("p/p.go:4 comment-is-a-pointer", "src/a.ts:1 no-typographic-characters")
    }

    @Test
    fun `a writing rule keeps an avoided word where no-avoided-words-in-comments does not run on the file`() {
        val files =
            mapOf(
                "src/a.ts" to "// Under the hood, the cache.\nconst a = 1;\n",
                "p/p.go" to "package p\n\n// Under the hood, the cache.\nfunc F() {}\n"
            )
        val avoid = "[vocabulary.avoid]\n\"under the hood\" = \"inside\"\n"

        val alone = check(files, WRITING + avoid)
        val go =
            check(files, "[comments]\nlanguages = [\"go\"]\nrules = [\"no-avoided-words-in-comments\"]\n$WRITING$avoid")

        assertThat(alone).containsExactly("p/p.go:3 no-figurative-jargon", "src/a.ts:1 no-figurative-jargon")
        assertThat(go).containsExactly("p/p.go:3 no-avoided-words-in-comments", "src/a.ts:1 no-figurative-jargon")
    }

    @Test
    fun `a glob of the exclude list of the comment table leaves the file out of the writing rules as well`() {
        val files =
            mapOf(
                "src/a.ts" to "// The cache — the copy.\nconst a = 1;\n",
                "vendor/b.ts" to "// The cache — the copy.\nconst b = 1;\n"
            )

        val violations = check(files, "[comments]\nexclude = [\"vendor/**\"]\n$WRITING")

        assertThat(violations).containsExactly("src/a.ts:1 no-typographic-characters")
    }

    @Test
    fun `the comment rules leave out the copies that vendor writes, the test data, and the generated files`() {
        val repository = GitRepository.init(dir.resolve("vendored"))
        repository.write("bin/deploy.sh", "#!/bin/sh\ntrue\n# Deploys the stack.\ntrue\n")
        repository.write("tests/fixtures/stub.sh", "#!/bin/sh\ntrue\n# Answers every call.\ntrue\n")
        repository.write("dist/app.js", "exports.a = 1\n// The build.\nexports.b = 2\n")
        val config =
            Config(
                Toml.parse("[comments]\nlanguages = [\"shell\", \"typescript\"]\n[vendor]\nlanguages = [\"shell\"]\n")
            )
        Vendor(repository.root, config, version = "2026-12").write()
        val copies =
            listOf(
                ".claude/hooks/code-slop-hook.sh",
                ".claude/hooks/code-slop.sh",
                ".claude/code-slop/catalog/mutation/shell-sampler/mutation-run.sh"
            )

        val all = CommentCheck().check(CheckRequest(repository.root, config, CheckTarget.Files(emptyList())))
        val edited =
            CommentCheck().check(
                CheckRequest(repository.root, config, CheckTarget.Files(copies.map(Path::of)))
            )

        assertThat(copies.map { repository.root.resolve(it) }).allMatch { Files.isRegularFile(it) }
        assertThat(all.violations.map { it.path }.distinct()).containsExactly("bin/deploy.sh")
        assertThat(edited.violations).isEmpty()
    }

    @Test
    fun `a glob of the exclude list of the comment table leaves out a requested file as well`() {
        val repository = GitRepository.init(dir.resolve("requested"))
        repository.write("vendor/b.ts", "// The cache — the copy.\nconst b = 1;\n")
        val config = Config(Toml.parse("[comments]\nexclude = [\"vendor/**\"]\n$WRITING"))

        val result =
            CommentCheck().check(
                CheckRequest(repository.root, config, CheckTarget.Files(listOf(Path.of("vendor/b.ts"))))
            )

        assertThat(result.violations).isEmpty()
    }

    @Test
    fun `without the languages of the comment table and without comments in the kinds, the check reports this`() {
        val result = result(mapOf("src/a.ts" to "// The cache — the copy.\nconst a = 1;\n"), DOC_ONLY)

        assertThat(result.violations).isEmpty()
        assertThat(result.notes.single()).contains("[comments] languages", "[writing] kinds")
    }

    private companion object {
        val RULE = Regex("""\(([a-z]+(?:-[a-z]+)+)[:)]""")
        const val WRITING = "[writing]\nkinds = [\"comment\"]\n"
        const val DOC_ONLY = "[writing]\nkinds = [\"doc\"]\n"
    }
}

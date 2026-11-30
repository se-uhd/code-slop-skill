package de.seuhd.codeslop.cli.checks.comments

import de.seuhd.codeslop.cli.check.CheckRequest
import de.seuhd.codeslop.cli.check.CheckTarget
import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.checks.CommentCheck
import de.seuhd.codeslop.cli.checks.testing.GitRepository
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class CommentCheckCasesTest {
    @TempDir
    private lateinit var dir: Path

    private fun violations(
        files: Map<String, String>,
        toml: String,
        target: CheckTarget = CheckTarget.Files(emptyList())
    ): List<Violation> {
        val repository = GitRepository.init(dir.resolve("repo"))
        repository.write("docs/adr/001-a-decision.md", "# A decision\n\n## Context\n")
        repository.write("doc/adr/001-a-decision.md", "# A decision\n")
        files.forEach { (path, text) -> repository.write(path, text) }
        return CommentCheck().check(CheckRequest(repository.root, Config(Toml.parse(toml)), target)).violations
    }

    private fun check(
        files: Map<String, String>,
        toml: String,
        target: CheckTarget = CheckTarget.Files(emptyList())
    ): List<String> =
        violations(files, toml, target).map {
            "${it.path}:${it.line} ${it.message.substringAfterLast('(').removeSuffix(").")}"
        }

    @Test
    fun `a one-line pointer to an existing target passes, and any other comment fails`() {
        val code =
            """
            // ADR-001 the closing line stays
            // docs/adr/001-a-decision.md#context
            const a = 1;

            // External: https://example.org/x The client cuts the line.
            const b = /^\/\//.test(s); // A plain comment.
            // ADR-099 a missing record
            // docs/adr/001-a-decision.md#missing
            // A comment
            // of two lines.
            """.trimIndent()

        val violations = check(mapOf("src/a.ts" to code), PI_MAIL)

        assertThat(
            violations
        ).containsExactly(
            "src/a.ts:1 short-pointer",
            "src/a.ts:6 comment-is-a-pointer",
            "src/a.ts:7 comment-is-a-pointer"
        )
    }

    @Test
    fun `a directive exempts its group, and a long doc comment fails`() {
        val code =
            """
            // eslint-disable-next-line no-console
            // because the user reads the output
            console.log(x);

            /**
             * One.
             * Two.
             * Three.
             * Four.
             * Five.
             * Six.
             */
            export function f() {}
            """.trimIndent()

        assertThat(check(mapOf("src/b.mjs" to code), PI_MAIL)).containsExactly("src/b.mjs:5 short-doc-comment")
    }

    @Test
    fun `in Go, a lead comment documents a declaration, and a comment in a function body is a pointer`() {
        val code =
            """
            // Package p does one thing.
            package p

            // F does a.
            // It also does b.
            // And c.
            // And d.
            // And e.
            func F() {
            	// Retry once.
            	g() // ADR-001 one retry
            }

            type T struct {
            	Name string // the name of the user
            }
            """.trimIndent()

        assertThat(
            check(mapOf("p/p.go" to code), MATTERMOST)
        ).containsExactly("p/p.go:4 short-doc-comment", "p/p.go:10 comment-is-a-pointer")
    }

    @Test
    fun `the header of a shell script is its doc comment, and a language outside the configuration is left out`() {
        val script = "#!/usr/bin/env bash\n# Checks the files.\n# Second line.\nset -e\n# A plain comment.\ntrue\n"
        val violations =
            check(
                mapOf("bin/check" to script, "src/c.py" to "# A plain comment.\nx = 1\n"),
                "[comments]\nlanguages = [\"shell\"]\n"
            )

        assertThat(violations).containsExactly("bin/check:5 comment-is-a-pointer")
    }

    @Test
    fun `the anchors of the headings follow the slugs of GitHub`() {
        val slugs =
            CommentRules.slugs(
                "# Mail: paste\n## Mail: paste\n```\n# not a heading\n```\n## `code` and *emph*\n"
            )

        assertThat(slugs).containsExactlyInAnyOrder("mail-paste", "mail-paste-1", "code-and-emph")
    }

    @Test
    fun `with files, only these files are checked, and a range of commits checks every file`() {
        val files = mapOf("src/a.ts" to PLAIN, "src/b.ts" to PLAIN)

        val relative = check(files, TYPESCRIPT, CheckTarget.Files(listOf(Path.of("src/a.ts"))))
        val absolute = check(files, TYPESCRIPT, CheckTarget.Files(listOf(dir.resolve("repo/src/b.ts"))))
        val commits = check(files, TYPESCRIPT, CheckTarget.Commits("HEAD"))

        assertThat(relative).containsExactly("src/a.ts:1 comment-is-a-pointer")
        assertThat(absolute).containsExactly("src/b.ts:1 comment-is-a-pointer")
        assertThat(commits).containsExactly("src/a.ts:1 comment-is-a-pointer", "src/b.ts:1 comment-is-a-pointer")
    }

    @Test
    fun `a file that a glob of exclude matches is left out`() {
        val violations =
            check(mapOf("src/a.ts" to PLAIN, "vendor/b.ts" to PLAIN), "${TYPESCRIPT}exclude = [\"vendor/**\"]\n")

        assertThat(violations).containsExactly("src/a.ts:1 comment-is-a-pointer")
    }

    @Test
    fun `by default, a directive exempts only its own line, and an exemption comment is a directive`() {
        val code =
            """
            // eslint-disable-next-line no-console
            // because the user reads the output
            console.log(x);

            // code-slop: allow fixed-sleep the fake answers late
            wait(x);
            """.trimIndent()

        assertThat(check(mapOf("src/b.ts" to code), TYPESCRIPT)).containsExactly("src/b.ts:1 comment-is-a-pointer")
    }

    @Test
    fun `a pointer to a document names an existing file and an existing anchor, if the configuration allows it`() {
        val code =
            """
            // docs/adr/001-a-decision.md#context
            const a = 1;
            // docs/adr/001-a-decision.md
            const b = 1;
            // docs/adr/001-a-decision.md#missing
            const c = 1;
            // docs/missing.md
            const d = 1;
            // docs/adr/001-a-decision.md#context again
            const e = 1;
            """.trimIndent()

        val allowed = check(mapOf("src/d.ts" to code), PI_MAIL)
        val defaults = check(mapOf("src/d.ts" to code), TYPESCRIPT)

        assertThat(allowed).containsExactly("src/d.ts:5 comment-is-a-pointer", "src/d.ts:7 comment-is-a-pointer")
        assertThat(defaults).containsExactly(
            "src/d.ts:1 comment-is-a-pointer",
            "src/d.ts:3 comment-is-a-pointer",
            "src/d.ts:5 comment-is-a-pointer",
            "src/d.ts:7 comment-is-a-pointer",
            "src/d.ts:9 comment-is-a-pointer"
        )
    }

    @Test
    fun `a pointer to a draft names a file of the drafts folder when the configuration allows drafts`() {
        val code = "# ADR-auth-flow-01 the login flow\nx = 1\n# ADR-auth-flow-02 a missing draft\ny = 2\n"
        val files = mapOf("docs/adr/drafts/auth-flow-01-login.md" to "# Login\n", "src/p.py" to code)

        val drafts = check(files, "[comments]\nlanguages = [\"python\"]\npointers = [\"adr\", \"adr-draft\"]\n")
        val records = check(files, "[comments]\nlanguages = [\"python\"]\n")

        assertThat(drafts).containsExactly("src/p.py:3 comment-is-a-pointer")
        assertThat(records).containsExactly("src/p.py:1 comment-is-a-pointer", "src/p.py:3 comment-is-a-pointer")
    }

    @Test
    fun `a pointer has at most three lines, and with pointer-lines one only an external constraint has more`() {
        val code =
            """
            // ADR-001 one
            // two
            // three
            const a = 1;

            // ADR-001 one
            // two
            // three
            // four
            const b = 1;

            // External: https://example.org/x The client
            // cuts the line.
            const c = 1;
            """.trimIndent()

        val group = check(mapOf("src/e.ts" to code), TYPESCRIPT)
        val one = check(mapOf("src/e.ts" to code), "${TYPESCRIPT}pointer-lines = \"one\"\n")

        assertThat(group).containsExactly("src/e.ts:6 short-pointer")
        assertThat(one).containsExactly("src/e.ts:1 short-pointer", "src/e.ts:6 short-pointer")
    }

    @Test
    fun `a doc comment at its limit passes, and its blank lines count only with count-blank-doc-lines`() {
        val code =
            """
            /**
             * One.
             *
             * Two.
             * Three.
             * Four.
             * Five.
             */
            export function f() {}
            /**/
            """.trimIndent()

        val skipped = check(mapOf("src/f.ts" to code), "${TYPESCRIPT}max-doc-lines = 5\n")
        val counted = check(mapOf("src/f.ts" to code), "${TYPESCRIPT}max-doc-lines = 5\ncount-blank-doc-lines = true\n")

        assertThat(skipped).isEmpty()
        assertThat(counted).containsExactly("src/f.ts:1 short-doc-comment")
    }

    @Test
    fun `a block comment drops its blank first and last lines before the rules`() {
        val code = "/*\n * ADR-001 the closing line stays\n */\nconst a = 1;\n"

        assertThat(check(mapOf("src/g.ts" to code), PI_MAIL)).isEmpty()
    }

    @Test
    fun `in Go, a body runs from the line after its brace to the closing brace, and an import is no declaration`() {
        val code =
            """
            // Package p does one thing.
            package p

            import (
            	"os" // the files
            )

            // G does a.
            func G() {
            	// Retry once.
            	var x int
            	_ = x
            } // Retry later.
            """.trimIndent()

        assertThat(
            check(mapOf("p/g.go" to code), MATTERMOST)
        ).containsExactly(
            "p/g.go:5 comment-is-a-pointer",
            "p/g.go:10 comment-is-a-pointer",
            "p/g.go:13 comment-is-a-pointer"
        )
    }

    private companion object {
        const val PLAIN = "// A plain comment.\nconst a = 1;\n"
        const val TYPESCRIPT = "[comments]\nlanguages = [\"typescript\"]\n"
        const val PI_MAIL =
            "[comments]\nlanguages = [\"typescript\"]\nadr-directory = \"docs/adr\"\n" +
                "pointers = [\"adr\", \"doc\", \"external\"]\npointer-lines = \"one\"\n" +
                "directive-exempts-group = true\nmax-doc-lines = 5\n"
        const val MATTERMOST =
            "[comments]\nlanguages = [\"go\"]\nmax-doc-lines = 4\nmax-package-lines = 17\n" +
                "count-blank-doc-lines = true\n"
    }
}

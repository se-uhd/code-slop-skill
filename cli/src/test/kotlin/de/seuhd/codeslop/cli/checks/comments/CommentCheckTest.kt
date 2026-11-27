package de.seuhd.codeslop.cli.checks.comments

import de.seuhd.codeslop.cli.check.CheckRequest
import de.seuhd.codeslop.cli.check.CheckResult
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

class CommentCheckTest {
    @TempDir
    private lateinit var dir: Path

    private fun result(
        files: Map<String, String>,
        toml: String
    ): CheckResult {
    }

    private fun violations(
        files: Map<String, String>,
        toml: String,
        target: CheckTarget = CheckTarget.Files(emptyList())
    ): List<Violation> {
        val repository = GitRepository.init(dir.resolve("repo"))
        repository.write("docs/adr/001-a-decision.md", "# A decision\n\n## Context\n")
        repository.write("doc/adr/001-a-decision.md", "# A decision\n")
        files.forEach { (path, text) -> repository.write(path, text) }
        return CommentCheck().check(
            CheckRequest(repository.root, Config(Toml.parse(toml)), CheckTarget.Files(emptyList()))
        )
    }

    private fun check(
        files: Map<String, String>,
        toml: String
    ): List<String> {
        val result = result(files, toml)
        return result.violations.map {
            "${it.path}:${it.line} ${it.message.substringAfterLast(
                '('
            ).removeSuffix(").")}"
        }
    }

    @Test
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

        assertThat(violations).containsExactly("src/a.ts:1 CM2", "src/a.ts:6 CM1", "src/a.ts:7 CM1")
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

        assertThat(check(mapOf("src/b.mjs" to code), PI_MAIL)).containsExactly("src/b.mjs:5 CM3")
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

        assertThat(check(mapOf("p/p.go" to code), MATTERMOST)).containsExactly("p/p.go:4 CM3", "p/p.go:10 CM1")
    }

    @Test
    fun `the header of a shell script is its doc comment, and a language outside the configuration is left out`() {
        val script = "#!/usr/bin/env bash\n# Checks the files.\n# Second line.\nset -e\n# A plain comment.\ntrue\n"
        val violations =
            check(
                mapOf("bin/check" to script, "src/c.py" to "# A plain comment.\nx = 1\n"),
                "[comments]\nlanguages = [\"shell\"]\n"
            )

        assertThat(violations).containsExactly("bin/check:5 CM1")
    }

    @Test
    fun `in Go, a signature over several lines or with struct braces in its result still opens a function body`() {
        val code =
            """
            package p

            // Long does a.
            func Long(
            	a int,
            ) error {
            	// Check the order.
            	return nil
            }

            // Done returns a channel.
            func (l *L) Done() <-chan struct{} {
            	// Close it later.
            	return nil
            }
            """.trimIndent()

        assertThat(check(mapOf("p/p.go" to code), MATTERMOST)).containsExactly("p/p.go:7 CM1", "p/p.go:13 CM1")
    }

    @Test
    fun `a shebang is a directive only on the first line`() {
        val script = "#!/usr/bin/env bash\nwork() {\n  #! A narrative comment.\n  true\n}\n"

        assertThat(check(mapOf("bin/a.sh" to script), "[comments]\nlanguages = [\"shell\"]\n"))
            .containsExactly("bin/a.sh:3 CM1")
    }

    @Test
    fun `without the languages in its configuration, a repository has no comment to check and the check says so`() {
        val result = result(mapOf("bin/a.sh" to "# A narrative comment.\ntrue\n"), "[markdown]\n")

        assertThat(result.violations).isEmpty()
        assertThat(result.notes.single()).contains("[comments] languages")
    }

    @Test
    fun `a line with only a valid escape hatch is no comment text, and the rest of its comment still counts`() {
        val code =
            """
            // code-slop: allow T3 the fake answers late
            const a = 1;

            // code-slop: allow CM2 the license text stays verbatim
            // External: https://example.org/x The text of the license.
            // Line two.
            // Line three.
            // Line four.
            const b = 2;

            // code-slop: allow
            // A narrative comment.
            const c = 3;

            /**
             * One.
             * Two.
             * Three.
             * Four.
             * Five.
             * code-slop: allow CM3 the doc comment is generated
             */
            export function f() {}
            """.trimIndent()

        assertThat(check(mapOf("src/a.ts" to code), PI_MAIL)).containsExactly("src/a.ts:4 CM2", "src/a.ts:11 CM1")
    }

    @Test
    fun `a repository can require the escape hatch inside a pointer, so that a bare one fails as a comment`() {
        val code =
            "// code-slop: allow T3 the fake answers late\nconst a = 1;\n" +
                "// ADR-001 code-slop: allow T3 the fake answers late\nconst b = 2;\n"
        val toml = PI_MAIL + "[escape-hatch]\nafter = ['ADR-\\d{3} ']\n"

        assertThat(check(mapOf("src/a.ts" to code), toml)).containsExactly("src/a.ts:1 CM1")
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
    fun `an ADR directory outside the repository is a failure of the check`() {
        val repository = GitRepository.init(dir.resolve("repo"))
        repository.write("a.ts", "// ADR-001 the reason\nconst a = 1\n")

        val result =
            CommentCheck().check(
                CheckRequest(
                    repository.root,
                    Config(Toml.parse("[comments]\nlanguages = [\"typescript\"]\nadr-directory = \"../adr\"\n")),
                    CheckTarget.Files(emptyList())
                )
            )

        assertThat(result.exitCode).isEqualTo(CheckResult.EXIT_FAILURE)
    }

    @Test
    fun `with files, only these files are checked, and a range of commits checks every file`() {
        val files = mapOf("src/a.ts" to PLAIN, "src/b.ts" to PLAIN)

        val relative = check(files, TYPESCRIPT, CheckTarget.Files(listOf(Path.of("src/a.ts"))))
        val absolute = check(files, TYPESCRIPT, CheckTarget.Files(listOf(dir.resolve("repo/src/b.ts"))))
        val commits = check(files, TYPESCRIPT, CheckTarget.Commits("HEAD"))

        assertThat(relative).containsExactly("src/a.ts:1 CM1")
        assertThat(absolute).containsExactly("src/b.ts:1 CM1")
        assertThat(commits).containsExactly("src/a.ts:1 CM1", "src/b.ts:1 CM1")
    }

    @Test
    fun `a file that a glob of exclude matches is left out`() {
        val violations =
            check(mapOf("src/a.ts" to PLAIN, "vendor/b.ts" to PLAIN), "${TYPESCRIPT}exclude = [\"vendor/**\"]\n")

        assertThat(violations).containsExactly("src/a.ts:1 CM1")
    }

    @Test
    fun `a file without an extension is code only after a shebang of Python or a shell`() {
        val files =
            mapOf(
                "bin/py" to "#!/usr/bin/env python3\n# A plain comment.\nx = 1\n",
                "bin/node" to "#!/usr/bin/env node\n// A plain comment.\n",
                "bin/plain" to "# A plain comment.\n",
                "notes.txt" to "# A plain comment.\n"
            )

        assertThat(check(files, "")).containsExactly("bin/py:1 CM1")
    }

    @Test
    fun `the header of a shell script after a blank line is its doc comment, and a comment after code is not`() {
        val script = "#!/bin/sh\n\n# Checks the files.\n# Second line.\nset -e\n# A plain comment.\ntrue\n"

        assertThat(check(mapOf("bin/check.sh" to script), "")).containsExactly("bin/check.sh:6 CM1")
    }

    @Test
    fun `by default, a directive exempts only its own line, and the escape hatch is a directive`() {
        val code =
            """
            // eslint-disable-next-line no-console
            // because the user reads the output
            console.log(x);

            // code-slop: allow I5 the fake answers late
            wait(x);
            """.trimIndent()

        assertThat(check(mapOf("src/b.ts" to code), TYPESCRIPT)).containsExactly("src/b.ts:1 CM1")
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

        assertThat(allowed).containsExactly("src/d.ts:5 CM1", "src/d.ts:7 CM1")
        assertThat(defaults).containsExactly(
            "src/d.ts:1 CM1",
            "src/d.ts:3 CM1",
            "src/d.ts:5 CM1",
            "src/d.ts:7 CM1",
            "src/d.ts:9 CM1"
        )
    }

    @Test
    fun `a pointer to a draft names a file of the drafts folder when the configuration allows drafts`() {
        val code = "# ADR-auth-flow-01 the login flow\nx = 1\n# ADR-auth-flow-02 a missing draft\ny = 2\n"
        val files = mapOf("doc/adr/drafts/auth-flow-01-login.md" to "# Login\n", "src/p.py" to code)

        val drafts = check(files, "[comments]\nlanguages = [\"python\"]\npointers = [\"adr\", \"adr-draft\"]\n")
        val records = check(files, "[comments]\nlanguages = [\"python\"]\n")

        assertThat(drafts).containsExactly("src/p.py:3 CM1")
        assertThat(records).containsExactly("src/p.py:1 CM1", "src/p.py:3 CM1")
    }

    @Test
    fun `the message of a comment that is no pointer names only the forms that the configuration allows`() {
        val code = mapOf("src/p.py" to "# A plain comment.\nx = 1\n")

        val adr = violations(code, "[comments]\npointers = [\"adr\"]\n").single().message
        val others = violations(code, "[comments]\npointers = [\"doc\", \"external\"]\n").single().message

        assertThat(adr).endsWith(" with 'ADR-NNN <text>' (CM1).").doesNotContain("docs/<file>", "External:")
        assertThat(others).contains("docs/<file>.md", "External:").doesNotContain("ADR-NNN")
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

        assertThat(group).containsExactly("src/e.ts:6 CM2")
        assertThat(one).containsExactly("src/e.ts:1 CM2", "src/e.ts:6 CM2")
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

        val skipped = check(mapOf("src/f.ts" to code), TYPESCRIPT)
        val counted = check(mapOf("src/f.ts" to code), "${TYPESCRIPT}count-blank-doc-lines = true\n")

        assertThat(skipped).isEmpty()
        assertThat(counted).containsExactly("src/f.ts:1 CM3")
    }

    @Test
    fun `a block comment drops its blank first and last lines before the rules`() {
        val code = "/*\n * ADR-001 the closing line stays\n */\nconst a = 1;\n"

        assertThat(check(mapOf("src/g.ts" to code), PI_MAIL)).isEmpty()
    }

    @Test
    fun `the doc markers of Swift and Lua mark doc comments, and an empty doc line is blank`() {
        val swift = "/// One.\n///\n/// Two.\n/// Three.\n/// Four.\n/// Five.\nfunc f() {}\n"
        val lua = "--- One.\n--- Two.\nlocal function f() end\n--[[ A plain comment. ]]\nf()\n"

        assertThat(check(mapOf("src/h.swift" to swift, "src/h.lua" to lua), "")).containsExactly("src/h.lua:4 CM1")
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
        ).containsExactly("p/g.go:5 CM1", "p/g.go:10 CM1", "p/g.go:13 CM1")
    }

    private companion object {
        const val PLAIN = "// A plain comment.\nconst a = 1;\n"
        const val TYPESCRIPT = "[comments]\nlanguages = [\"typescript\"]\n"
        const val PI_MAIL =
            "[comments]\nlanguages = [\"typescript\"]\nadr-directory = \"docs/adr\"\n" +
                "pointers = [\"adr\", \"doc\", \"external\"]\npointer-lines = \"one\"\ndirective-exempts-group = true\n"
        const val MATTERMOST =
            "[comments]\nlanguages = [\"go\"]\nmax-doc-lines = 4\nmax-package-lines = 17\ncount-blank-doc-lines = true\n"
    }
}

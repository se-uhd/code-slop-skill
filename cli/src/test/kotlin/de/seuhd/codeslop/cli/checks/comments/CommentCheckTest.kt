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

class CommentCheckTest {
    @TempDir
    private lateinit var dir: Path

    private fun result(
        files: Map<String, String>,
        toml: String
    ): CheckResult {
        val repository = GitRepository.init(dir.resolve("repo"))
        repository.write("docs/adr/001-a-decision.md", "# A decision\n\n## Context\n")
        repository.write("doc/adr/001-a-decision.md", "# A decision\n")
        files.forEach { [path, text] -> repository.write(path, text) }
        return CommentCheck().check(
            CheckRequest(repository.root, Config(Toml.parse(toml)), CheckTarget.Files(emptyList()))
        )
    }

    private fun check(
        files: Map<String, String>,
        toml: String
    ): List<String> {
        val result = result(files, toml)
        return result.issues.map {
            "${it.path}:${it.line} ${it.kind}"
        }
    }

    @Test
    fun `a one-line reference to an existing target passes, and any other comment fails`() {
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

        val issues = check(mapOf("src/a.ts" to code), PI_MAIL)

        assertThat(
            issues
        ).containsExactly(
            "src/a.ts:1 long-reference",
            "src/a.ts:6 comment-that-is-not-a-reference",
            "src/a.ts:7 reference-to-missing-record"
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

        assertThat(check(mapOf("src/b.mjs" to code), PI_MAIL)).containsExactly("src/b.mjs:5 long-doc-comment")
    }

    @Test
    fun `in Go, a lead comment documents a declaration, and a comment in a function body is a reference`() {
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
        ).containsExactly("p/p.go:4 long-doc-comment", "p/p.go:10 comment-that-is-not-a-reference")
    }

    @Test
    fun `the header of a shell script is its doc comment, and a language outside the configuration is left out`() {
        val script = "#!/usr/bin/env bash\n# Checks the files.\n# Second line.\nset -e\n# A plain comment.\ntrue\n"
        val issues =
            check(
                mapOf("bin/check" to script, "src/c.py" to "# A plain comment.\nx = 1\n"),
                "[comments]\nlanguages = [\"shell\"]\n"
            )

        assertThat(issues).containsExactly("bin/check:5 comment-that-is-not-a-reference")
    }

    @Test
    fun `a script without an extension has the language whose adapter names the interpreter of its shebang`() {
        val lua = "#!/usr/bin/env lua5.4\nlocal a = 1\n-- A plain comment.\nprint(a)\n"
        val python = "#!/usr/bin/env -S python3 -u\na = 1\n# A plain comment.\nprint(a)\n"
        val notify = "#!/usr/bin/osascript\nset a to 1\n-- A plain comment.\ndisplay dialog a\n"
        val ruby = "#!/usr/bin/env ruby\n# A comment.\n"
        val issues =
            check(
                mapOf("bin/release" to lua, "bin/report" to python, "bin/notify" to notify, "bin/other" to ruby),
                "[comments]\nlanguages = [\"lua\", \"python\", \"applescript\"]\n"
            )

        assertThat(
            issues
        ).containsExactly(
            "bin/notify:3 comment-that-is-not-a-reference",
            "bin/release:3 comment-that-is-not-a-reference",
            "bin/report:3 comment-that-is-not-a-reference"
        )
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

        assertThat(
            check(mapOf("p/p.go" to code), MATTERMOST)
        ).containsExactly("p/p.go:7 comment-that-is-not-a-reference", "p/p.go:13 comment-that-is-not-a-reference")
    }

    @Test
    fun `a shebang is a directive only on the first line`() {
        val script = "#!/usr/bin/env bash\nwork() {\n  #! A narrative comment.\n  true\n}\n"

        assertThat(check(mapOf("bin/a.sh" to script), "[comments]\nlanguages = [\"shell\"]\n"))
            .containsExactly("bin/a.sh:3 comment-that-is-not-a-reference")
    }

    @Test
    fun `without languages in its configuration, a repository has no comment to check and the check reports this`() {
        val result = result(mapOf("bin/a.sh" to "# A narrative comment.\ntrue\n"), "[markdown]\n")

        assertThat(result.issues).isEmpty()
        assertThat(result.notes.single()).contains("[comments] languages")
    }

    @Test
    fun `the lines of a valid suppression comment are no comment text, and the rest of its comment still counts`() {
        val code =
            """
            // code-slop: allow neverfail-test the fake answers late
            const a = 1;

            // code-slop: allow short-reference the license
            // text stays verbatim
            // as the license asks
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
             * code-slop: allow short-doc-comment the doc comment is generated
             */
            export function f() {}
            """.trimIndent()

        assertThat(
            check(mapOf("src/a.ts" to code), PI_MAIL)
        ).containsExactly("src/a.ts:4 long-reference", "src/a.ts:13 comment-that-is-not-a-reference")
    }

    @Test
    fun `a repository can require the suppression comment inside a reference, so that a bare one fails as a comment`() {
        val code =
            "// code-slop: allow neverfail-test the fake answers late\nconst a = 1;\n" +
                "// ADR-001 code-slop: allow neverfail-test the fake answers late\nconst b = 2;\n"
        val toml = "$PI_MAIL[suppressions]\nafter = ['ADR-\\d{3} ']\n"

        assertThat(check(mapOf("src/a.ts" to code), toml)).containsExactly("src/a.ts:1 comment-that-is-not-a-reference")
    }

    @Test
    fun `a rule of comments rules that check-comments does not know is a failure of the check`() {
        val result =
            result(
                mapOf("src/a.ts" to "const a = 1;\n"),
                "[comments]\nlanguages = [\"typescript\"]\nrules = [\"typed-characters-in-comments\"]\n"
            )

        assertThat(result.exitCode).isEqualTo(CheckResult.EXIT_FAILURE)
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

    private companion object {
        const val PI_MAIL =
            "[comments]\nlanguages = [\"typescript\"]\nadr-directory = \"docs/adr\"\n" +
                "references = [\"adr\", \"doc\", \"external\"]\nreference-lines = \"one\"\n" +
                "directive-exempts-group = true\nmax-doc-lines = 5\n"
        const val MATTERMOST =
            "[comments]\nlanguages = [\"go\"]\nmax-doc-lines = 4\nmax-package-lines = 17\n" +
                "count-blank-doc-lines = true\n"
    }
}

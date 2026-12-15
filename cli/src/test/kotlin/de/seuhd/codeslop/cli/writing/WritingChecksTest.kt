package de.seuhd.codeslop.cli.writing

import de.seuhd.codeslop.cli.check.CheckRequest
import de.seuhd.codeslop.cli.check.CheckTarget
import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.checks.CommentCheck
import de.seuhd.codeslop.cli.checks.CommitCheck
import de.seuhd.codeslop.cli.checks.MarkdownCheck
import de.seuhd.codeslop.cli.checks.MessageCheck
import de.seuhd.codeslop.cli.checks.testing.GitRepository
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/** The writing rules in the checks for the kinds of text that the configuration of a repository lists. */
class WritingChecksTest {
    @TempDir
    private lateinit var dir: Path

    private fun config(toml: String) = Config(Toml.parse(toml))

    private fun rules(violations: List<Violation>): List<String> =
        violations.map {
            "${it.path}:${it.line ?: 0} ${RULE.find(it.message)?.groupValues?.get(1) ?: "-"}"
        }

    @Test
    fun `the settings name the kinds, the excluded files, and the rules turned off with a reason`() {
        val checks =
            WritingChecks(
                config(
                    "[writing]\nkinds = ['comment', 'name']\n" +
                        "exclude = [{ path = 'docs/**', reason = 'the docs quote' }, 'old/**', { path = 'x/**' }]\n" +
                        "[writing.rules.no-magic-adverbs]\nenabled = false\nreason = 'a reason'\n" +
                        "[writing.rules.no-appeal-to-familiarity]\nenabled = false\n" +
                        "[writing.rules.W99]\nenabled = false\nreason = 'a reason'\n"
                ),
                dir
            )

        assertThat(checks.kinds).containsExactly(TextKind.COMMENT)
        assertThat(checks.applies(TextKind.COMMENT, "src/a.kt")).isTrue()
        assertThat(checks.applies(TextKind.COMMENT, "docs/a.kt")).isFalse()
        assertThat(checks.applies(TextKind.COMMENT, "old/a.kt")).isTrue()
        assertThat(checks.applies(TextKind.DOC, "a.md")).isFalse()
        assertThat(checks.applies(TextKind.COMMENT, ".claude/code-slop/catalog/rules/a.toml")).isFalse()
        assertThat(checks.problems)
            .hasSize(5)
            .anyMatch { "name" in it }
            .anyMatch { "W99" in it }
            .anyMatch { "no-appeal-to-familiarity" in it }
            .anyMatch { "old/**" in it }
            .anyMatch { "x/**" in it }
        val passages = listOf(Passage(TextKind.COMMENT, "a.kt", 2, listOf("quietly utilize")))
        assertThat(rules(checks.violations(passages))).containsExactly("a.kt:2 no-inflated-verbs")
        assertThat(checks.violations(passages, withLine = false).single().message).startsWith("line 2 ")
    }

    @Test
    fun `the checks of comments, Markdown, and messages apply the rules of the kinds that a repository opts in to`() {
        val repository = GitRepository.init(dir.resolve("repo"))
        repository.write("src/Main.kt", "// Utilizes the cache\nfun main() {\n    println(\"Seamlessly started\")\n}\n")
        repository.write("src/MainTest.kt", "fun t() {\n    println(\"Seamlessly tested\")\n}\n")
        repository.write("README.md", "# Title\n\nThe tool leverages a cache.\n")
        repository.write("docs/limits.yml", "lineLength: 120\nfiles:\n  - glob: \"*.md\"\n    source: \"a test\"\n")
        val toml =
            "[comments]\nlanguages = ['kotlin']\nrules = ['no-avoided-words-in-comments']\n[markdown]\n" +
                "limits = 'docs/limits.yml'\n" +
                "[writing]\nkinds = ['comment', 'doc', 'message']\n"
        val request = CheckRequest(repository.root, config(toml), CheckTarget.Files(emptyList()))
        val off =
            CheckRequest(
                repository.root,
                config(toml.replace("kinds = ['comment', 'doc', 'message']", "")),
                request.target
            )

        assertThat(rules(CommentCheck().check(request).violations)).containsExactly("src/Main.kt:1 no-inflated-verbs")
        assertThat(rules(MarkdownCheck().check(request).violations)).containsExactly("README.md:3 no-inflated-verbs")
        assertThat(rules(MessageCheck().check(request).violations)).containsExactly("src/Main.kt:3 no-magic-adverbs")
        assertThat(CommentCheck().check(off).violations).isEmpty()
        assertThat(MarkdownCheck().check(off).violations).isEmpty()
        assertThat(MessageCheck().check(off).exitCode).isEqualTo(0)
        assertThat(MessageCheck().check(off).notes).isEmpty()
    }

    @Test
    fun `test data keeps its wording, and check-messages reads only the requested files`() {
        val repository = GitRepository.init(dir.resolve("repo"))
        repository.write("src/Main.kt", "fun main() {\n    println(\"Seamlessly started\")\n}\n")
        repository.write("src/Other.kt", "fun other() {\n    println(\"Seamlessly ended\")\n}\n")
        val toml = "[comments]\nlanguages = ['kotlin']\n[writing]\nkinds = ['comment', 'message']\n"
        val checks = WritingChecks(config(toml), repository.root)
        val request = CheckRequest(repository.root, config(toml), CheckTarget.Files(listOf(Path.of("src/Other.kt"))))

        assertThat(checks.applies(TextKind.COMMENT, "cli/src/test/resources/a.kt")).isFalse()
        assertThat(checks.applies(TextKind.COMMENT, "web/fixtures/a.ts")).isFalse()
        assertThat(rules(MessageCheck().check(request).violations)).containsExactly("src/Other.kt:2 no-magic-adverbs")
    }

    @Test
    fun `an exemption comment with the key of a writing rule exempts its lines in comments and Markdown`() {
        val repository = GitRepository.init(dir.resolve("repo"))
        repository.write(
            "src/Main.kt",
            "// code-slop: allow no-inflated-verbs the comment quotes a name\n// Utilizes the cache\n" +
                "fun main() {}\n\n// Utilizes more\nfun other() {}\n"
        )
        repository.write(
            "README.md",
            "# Title\n\n<!-- code-slop: allow no-inflated-verbs the paragraph quotes a name -->\n" +
                "The tool leverages a cache.\n\n" +
                "It leverages more.\n\n<!-- code-slop: allow no-inflated-verbs -->\n"
        )
        repository.write("docs/limits.yml", "lineLength: 120\nfiles:\n  - glob: \"*.md\"\n    source: \"a test\"\n")
        val toml =
            "[comments]\nlanguages = ['kotlin']\nrules = ['no-avoided-words-in-comments']\n[markdown]\n" +
                "limits = 'docs/limits.yml'\n" +
                "[writing]\nkinds = ['comment', 'doc']\n"
        val request = CheckRequest(repository.root, config(toml), CheckTarget.Files(emptyList()))

        assertThat(rules(CommentCheck().check(request).violations)).containsExactly("src/Main.kt:5 no-inflated-verbs")
        assertThat(
            rules(MarkdownCheck().check(request).violations)
        ).containsExactly("README.md:8 -", "README.md:6 no-inflated-verbs")
    }

    @Test
    fun `an exemption comment in check-messages covers its own line or the statement below it`() {
        val repository = GitRepository.init(dir.resolve("repo"))
        repository.write(
            "src/Main.kt",
            "fun main() {\n" +
                "    // code-slop: allow no-typographic-characters the arrow separates the fields of the output\n" +
                "    println(\"old \u2192 new\")\n" +
                "    println(\"first \u2192 second\") // code-slop: allow no-typographic-characters the format has " +
                "the arrow\n" +
                "    println(\"left \u2192 right\")\n}\n"
        )
        val toml = "[comments]\nlanguages = ['kotlin']\n[writing]\nkinds = ['message']\n"
        val request = CheckRequest(repository.root, config(toml), CheckTarget.Files(emptyList()))

        assertThat(
            rules(MessageCheck().check(request).violations)
        ).containsExactly("src/Main.kt:5 no-typographic-characters")
    }

    @Test
    fun `an exemption comment in check-comments covers the comment or the declaration below it, not a body`() {
        val repository = GitRepository.init(dir.resolve("repo"))
        repository.write(
            "src/F.kt",
            "package a\n\n// code-slop: allow no-magic-adverbs the log level is named quietly in the API\n" +
                "// The logger effortlessly drops events.\nclass F {\n" +
                "    // The buffer effortlessly grows.\n    fun a() = 1\n\n" +
                "    // Another comment that seamlessly says effortlessly.\n    fun b() = 2\n}\n\n" +
                "// The writer seamlessly flushes.\n" +
                "// code-slop: allow no-magic-adverbs the word is the name of the mode\n" +
                "fun c(\n    a: Int, // effortlessly\n) = 3 // It effortlessly returns.\n\n" +
                "// code-slop: allow no-magic-adverbs the doc comment below names the mode of the API\n" +
                "/** Flushes effortlessly. */\n" +
                "fun d() {\n    // It effortlessly loops.\n}\n"
        )
        val toml =
            "[comments]\nlanguages = ['kotlin']\nrules = ['no-avoided-words-in-comments']\n[writing]\n" +
                "kinds = ['comment']\n"
        val request = CheckRequest(repository.root, config(toml), CheckTarget.Files(emptyList()))

        assertThat(rules(CommentCheck().check(request).violations))
            .containsExactly(
                "src/F.kt:6 no-magic-adverbs",
                "src/F.kt:9 no-magic-adverbs",
                "src/F.kt:9 no-magic-adverbs",
                "src/F.kt:13 no-magic-adverbs",
                "src/F.kt:22 no-magic-adverbs"
            )
    }

    @Test
    fun `check-comments leaves an avoided word to no-avoided-words-in-comments only when that rule runs`() {
        val repository = GitRepository.init(dir.resolve("repo"))
        repository.write("src/Q.kt", "// The logger effortlessly drops events.\nfun a() = 1\n")

        fun check(rules: String): List<String> {
            val toml =
                "[comments]\nlanguages = ['kotlin']\nrules = ['$rules']\n" +
                    "[vocabulary.avoid]\neffortlessly = 'the fact'\n[writing]\nkinds = ['comment']\n"
            val request = CheckRequest(repository.root, config(toml), CheckTarget.Files(emptyList()))
            return CommentCheck().check(request).violations.map {
                if ("(no-avoided-words-in-comments)" in
                    it.message
                ) {
                    "no-avoided-words-in-comments"
                } else {
                    rules(listOf(it)).single()
                }
            }
        }

        assertThat(
            check("short-pointer")
        ).contains("src/Q.kt:1 no-magic-adverbs").doesNotContain("no-avoided-words-in-comments")
        assertThat(check("no-avoided-words-in-comments")).containsExactly("no-avoided-words-in-comments")
    }

    @Test
    fun `a setting of the wrong type, an unknown key, and a looser maximum without a reason are problems`() {
        fun problems(toml: String) = WritingChecks(config("[writing]\n$toml"), dir).problems

        assertThat(problems("kinds = 'comment'\n")).hasSize(1)
        assertThat(problems("kind = ['comment']\n")).hasSize(1)
        assertThat(problems("exclude = 'a/**'\n")).hasSize(1)
        assertThat(problems("max-sentence-words = 1000000\n")).hasSize(1)
        assertThat(problems("max-sentence-words = 36\n")).hasSize(1)
        assertThat(problems("max-sentence-words = 0\n")).hasSize(1)
        assertThat(problems("max-sentence-words = 'many'\n")).hasSize(1)
        assertThat(problems("max-sentence-words = { words = 50 }\n")).hasSize(1)
        assertThat(problems("rules = 'sentence-within-word-limit'\n")).hasSize(1)
        assertThat(problems("[writing.rules.no-magic-adverbs]\nenabled = 'no'\n")).hasSize(1)
        assertThat(problems("[writing.rules]\nno-magic-adverbs = 1\n")).hasSize(1)
        assertThat(problems("max-sentence-words = 35\nkinds = ['comment']\nexclude = []\n")).isEmpty()
        assertThat(problems("max-sentence-words = { words = 50, reason = 'the logs quote tables' }\n")).isEmpty()
        val loose =
            WritingChecks(
                config("[writing]\nmax-sentence-words = { words = 50, reason = 'the logs quote tables' }\n"),
                dir
            )
        val long = Passage(TextKind.COMMENT, "a.kt", 1, listOf((1..40).joinToString(" ") { "word" } + "."))
        assertThat(loose.violations(listOf(long))).isEmpty()
        assertThat(WritingChecks(config("[writing]\n"), dir).violations(listOf(long))).hasSize(1)
    }

    @Test
    fun `check-messages names the missing languages, and a problem of the settings fails every check`() {
        val repository = GitRepository.init(dir.resolve("repo"))
        repository.write("config/markdown/limits.yml", "lineLength: 120\nfiles: []\n")
        val noLanguages =
            CheckRequest(repository.root, config("[writing]\nkinds = ['message']\n"), CheckTarget.Files(emptyList()))
        val broken =
            CheckRequest(repository.root, config("[writing]\nkinds = ['prose']\n"), CheckTarget.Files(emptyList()))

        assertThat(MessageCheck().check(noLanguages).notes).hasSize(1)
        assertThat(MessageCheck().check(broken).failures).hasSize(1)
        assertThat(CommentCheck().check(broken).failures).hasSize(1)
        assertThat(MarkdownCheck().check(broken).failures).hasSize(1)
        assertThat(CommitCheck().check(broken.copy(target = CheckTarget.Commits("HEAD"))).failures).hasSize(1)
    }

    @Test
    fun `check-commit applies the rules of commit messages to a range and to a message file`() {
        val repository = GitRepository.init(dir.resolve("repo"))
        repository.write("a.txt", "a")
        repository.git("add", "-A")
        repository.git("commit", "-q", "--no-verify", "-m", "fix: keep a\n\n- This commit keeps a")
        repository.write("MSG", "fix: keep a\n\n- Keep a, which I need\n")
        val toml = "[writing]\nkinds = ['commit']\n"
        val range = CheckRequest(repository.root, config(toml), CheckTarget.Commits("HEAD"))
        val file = CheckRequest(repository.root, config(toml), CheckTarget.MessageFile(repository.root.resolve("MSG")))

        assertThat(rules(CommitCheck().check(range).violations)).anyMatch { it.endsWith(" no-self-announcement") }
        assertThat(
            rules(CommitCheck().check(file).violations)
        ).containsExactly("commit message:0 no-first-person-voice")
        assertThat(CommitCheck().check(file.copy(config = Config.EMPTY)).violations).isEmpty()
    }

    @Test
    fun `the report reads every kind of text with the candidates, and leaves out excluded and generated files`() {
        val repository = GitRepository.init(dir.resolve("repo"))
        repository.write("src/Main.kt", "// Utilizes the cache\nfun main() {\n    println(\"Seamlessly started\")\n}\n")
        repository.write("build/Gen.kt", "// Utilizes the cache\n")
        repository.write("README.md", "# Title\n\nFast. Simple. Tested.\n")
        repository.write("copy/a.md", "Utilize.\n")
        repository.git("add", "-A", "-f")
        repository.git("commit", "-q", "--no-verify", "-m", "fix: keep a\n\n- This commit keeps a")
        val report =
            WritingReport(
                repository.root,
                config("[writing]\nexclude = [{ path = 'copy/**', reason = 'a copy of a text' }]\n")
            )

        val all = report.findings(TextKind.entries.toSet(), null, "HEAD", 5, candidates = true)
        val deterministic =
            report.findings(
                setOf(TextKind.COMMENT),
                listOf("src/Main.kt"),
                null,
                null,
                candidates = false
            )

        assertThat(all.map { "${it.path}:${it.line} ${it.rule}" })
            .contains(
                "src/Main.kt:1 no-inflated-verbs",
                "src/Main.kt:3 no-magic-adverbs",
                "README.md:3 no-punchy-fragments"
            ).anyMatch { it.startsWith("commit ") && it.endsWith(" no-self-announcement") }
            .noneMatch { it.startsWith("build/") || it.startsWith("copy/") }
        assertThat(all.filter(report::candidate).map { it.rule }).containsExactly("no-punchy-fragments")
        assertThat(deterministic.map { it.rule }).containsExactly("no-inflated-verbs")
        assertThat(report.exclusions).containsExactly(WritingExclusion("copy/**", "a copy of a text"))
    }

    @Test
    fun `the report orders its findings by file and line and skips directives and the messages of tests`() {
        val repository = GitRepository.init(dir.resolve("ordered"))
        repository.write(
            "src/Main.kt",
            "// Utilizes the cache\n// noinspection Utilizes the cache\nfun main() = println(\"Seamlessly started\")\n"
        )
        repository.write("a/B.kt", "val b = 1\n// Utilizes the cache\n")
        repository.write("src/test/kotlin/MainTest.kt", "fun t() = println(\"Seamlessly started\")\n")

        val findings =
            WritingReport(repository.root, Config.EMPTY).findings(
                setOf(TextKind.COMMENT, TextKind.MESSAGE),
                null,
                null,
                null,
                candidates = false
            )

        assertThat(findings.map { "${it.path}:${it.line} ${it.rule}" })
            .containsExactly(
                "a/B.kt:2 no-inflated-verbs",
                "src/Main.kt:1 no-inflated-verbs",
                "src/Main.kt:3 no-magic-adverbs"
            )
    }

    @Test
    fun `the checks leave out the generated files of a language adapter, as the report does`() {
        val repository = GitRepository.init(dir.resolve("generated"))
        repository.write("src/app.ts", "// The build \u2014 a copy.\nexport const a = 1\n")
        repository.write("dist/app.js", "// The build \u2014 a copy.\nexports.a = 1\n")
        val toml = "[comments]\nlanguages = ['typescript']\nrules = []\n[writing]\nkinds = ['comment']\n"

        val check = CommentCheck().check(CheckRequest(repository.root, config(toml), CheckTarget.Files(emptyList())))
        val report =
            WritingReport(repository.root, config(toml)).findings(
                setOf(TextKind.COMMENT),
                null,
                null,
                null,
                candidates = false
            )

        assertThat(rules(check.violations)).contains("src/app.ts:1 no-typographic-characters").noneMatch {
            it.startsWith("dist/")
        }
        assertThat(report.map { "${it.path}:${it.line} ${it.rule}" })
            .contains("src/app.ts:1 no-typographic-characters")
            .noneMatch { it.startsWith("dist/") }
    }

    @Test
    fun `the checks and the report read a script without an extension by the interpreter of its shebang`() {
        val repository = GitRepository.init(dir.resolve("scripts"))
        val script = "#!/usr/bin/env bash\n# Utilizes the cache.\necho \"Seamlessly sent\"\n"
        repository.write("bin/notify", script)
        repository.write(
            "tools/.venv/bin/pip",
            "#!/usr/bin/env python3\n# Utilizes the cache.\nprint(\"Seamlessly\")\n"
        )
        repository.write("bin/README", "Utilizes the cache.\n")
        val toml = "[messages]\nlanguages = ['shell', 'python']\n[writing]\nkinds = ['comment', 'message']\n"
        val request = CheckRequest(repository.root, config(toml), CheckTarget.Files(emptyList()))

        val comments = CommentCheck().check(request).violations
        val messages = MessageCheck().check(request).violations
        val report =
            WritingReport(repository.root, config(toml)).findings(
                setOf(TextKind.COMMENT, TextKind.MESSAGE),
                null,
                null,
                null,
                candidates = false
            )

        assertThat(rules(comments)).containsExactly("bin/notify:2 no-inflated-verbs")
        assertThat(rules(messages)).containsExactly("bin/notify:3 no-magic-adverbs")
        assertThat(report.map { "${it.path}:${it.line} ${it.rule}" })
            .containsExactly("bin/notify:2 no-inflated-verbs", "bin/notify:3 no-magic-adverbs")
    }

    @Test
    fun `the checks and the report read the comments and messages of jq and the comments of the units of systemd`() {
        val repository = GitRepository.init(dir.resolve("jq"))
        repository.write("lib/mac-report.jq", LINES + "def report: error(\"The report seamlessly failed\");\n")
        repository.write("systemd/poll.timer", "# Utilizes the queue.\n[Timer]\nOnCalendar=minutely ; utilizes it\n")
        val toml = "[messages]\nlanguages = ['jq']\n[writing]\nkinds = ['comment', 'message']\n"
        val request = CheckRequest(repository.root, config(toml), CheckTarget.Files(emptyList()))

        val comments = CommentCheck().check(request).violations
        val messages = MessageCheck().check(request).violations
        val report =
            WritingReport(repository.root, config(toml)).findings(
                setOf(TextKind.COMMENT, TextKind.MESSAGE),
                null,
                null,
                null,
                candidates = false
            )

        assertThat(rules(comments)).containsExactly(
            "lib/mac-report.jq:1 sentence-within-word-limit",
            "lib/mac-report.jq:4 sentence-within-word-limit",
            "systemd/poll.timer:1 no-inflated-verbs"
        )
        assertThat(rules(messages)).containsExactly("lib/mac-report.jq:8 no-magic-adverbs")
        assertThat(report.map { "${it.path}:${it.line} ${it.rule}" }).containsExactly(
            "lib/mac-report.jq:1 sentence-within-word-limit",
            "lib/mac-report.jq:4 sentence-within-word-limit",
            "lib/mac-report.jq:8 no-magic-adverbs",
            "systemd/poll.timer:1 no-inflated-verbs"
        )
    }

    @Test
    fun `the checks and the report read the comments of configuration files and none of their strings`() {
        val repository = GitRepository.init(dir.resolve("config"))
        repository.write("mise.toml", "[tools]\njava = \"utilizes # x\" # The hook utilizes the jar.\n")
        repository.write("limits.yml", "run: |\n  # The script utilizes it.\n# It utilizes the limits.\nmax: 1\n")
        repository.write("a.plist", "<plist>\n<![CDATA[<!-- utilizes -->]]>\n<!-- The job utilizes it. -->\n</plist>\n")
        repository.write("tests/Dockerfile", "FROM a\nRUN echo # utilizes\n# The image utilizes a cache.\nRUN true\n")
        repository.write(".shellcheckrc", "source-path=\"a # utilizes\" # The path utilizes the script.\n")
        repository.write("mac/newsyslog.conf", "/var/log/a\\#utilizes.log 640 3 1000 * J # The entry utilizes it.\n")
        val toml = "[writing]\nkinds = ['comment']\n"
        val request = CheckRequest(repository.root, config(toml), CheckTarget.Files(emptyList()))

        val comments = CommentCheck().check(request).violations
        val report =
            WritingReport(repository.root, config(toml)).findings(setOf(TextKind.COMMENT), null, null, null, false)
        val expected =
            listOf(
                ".shellcheckrc:1 no-inflated-verbs",
                "a.plist:3 no-inflated-verbs",
                "limits.yml:3 no-inflated-verbs",
                "mac/newsyslog.conf:1 no-inflated-verbs",
                "mise.toml:2 no-inflated-verbs",
                "tests/Dockerfile:3 no-inflated-verbs"
            )

        assertThat(rules(comments)).containsExactlyInAnyOrderElementsOf(expected)
        assertThat(report.map { "${it.path}:${it.line} ${it.rule}" }).containsExactlyInAnyOrderElementsOf(expected)
    }

    @Test
    fun `the report leaves out the lines that an exemption comment exempts, as the checks do`() {
        val repository = GitRepository.init(dir.resolve("exempted"))
        repository.write(
            "src/Main.kt",
            "// code-slop: allow no-inflated-verbs the comment quotes the old name\n// Utilizes the cache\n" +
                "fun main() = 1\n"
        )
        repository.write(
            "README.md",
            "# Title\n\n<!-- code-slop: allow no-typographic-characters the dash quotes the log -->\n" +
                "The build \u2014 a copy.\n"
        )
        val toml = "[comments]\nlanguages = ['kotlin']\nrules = []\n[writing]\nkinds = ['comment']\n"

        val check = CommentCheck().check(CheckRequest(repository.root, config(toml), CheckTarget.Files(emptyList())))
        val report =
            WritingReport(repository.root, config(toml)).findings(
                setOf(TextKind.COMMENT, TextKind.DOC),
                listOf("src/Main.kt", "README.md"),
                null,
                null,
                candidates = false
            )

        assertThat(check.violations).isEmpty()
        assertThat(report).isEmpty()
    }

    private companion object {
        val RULE = Regex("""\(([a-z]+(?:-[a-z]+)+):""")

        /** The doc comment of `lines` in `lib/mac-report.jq` of seuhd-infra, with sentences of 48 and 40 words. */
        const val LINES =
            "# The lines that mac-check reads from the report in the input: \"section KIND STATUS TIME\" for\n" +
                "# each section, and \"item KIND ID INSTALLED CURRENT NAME\" for each pending update that is not\n" +
                "# one of macOS itself, each outdated package of Homebrew, and each outdated app, sorted by\n" +
                "# name. Two updates with the same title give one line. Only NAME can have a space, and no ID\n" +
                "# starts with a slash or has a backtick, so that mac-check can keep a line of its own under\n" +
                "# such an ID and can put each field in a code span.\n" +
                "def lines: \"section brew \\(.brew.status) \\(.brew.checked_at)\";\n"
    }
}

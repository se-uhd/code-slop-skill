package de.seuhd.codeslop.cli.writing

import com.sun.net.httpserver.HttpServer
import de.seuhd.codeslop.cli.catalog.Catalog
import de.seuhd.codeslop.cli.catalog.CatalogCheck
import de.seuhd.codeslop.cli.catalog.Detection
import de.seuhd.codeslop.cli.catalog.Resources
import de.seuhd.codeslop.cli.check.AvoidedWords
import de.seuhd.codeslop.cli.check.CheckRequest
import de.seuhd.codeslop.cli.check.CheckTarget
import de.seuhd.codeslop.cli.check.ExemptionComment
import de.seuhd.codeslop.cli.checks.MessageCheck
import de.seuhd.codeslop.cli.checks.markdown.MarkdownExemptions
import de.seuhd.codeslop.cli.checks.testing.GitRepository
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Path

/** Edge cases of the writing rules: widths, boundaries, lines, and the parts that the examples do not cover. */
class WritingEdgesTest {
    @TempDir
    private lateinit var dir: Path

    private val rules = WritingRule.of(Catalog.bundled).associateBy { it.id }

    private fun found(
        id: String,
        passages: List<Passage>,
        context: WritingContext = WritingContext()
    ): List<Int> =
        Writing(listOf(rules.getValue(id)), context).findings(passages, Detection.entries.toSet()).map {
            it.line
        }

    private fun doc(text: String) = Sources.markdown("a.md", text.lines())

    private val dash = "\u2014"

    @Test
    fun `a wrap fills each line up to the width and carries a word before a marker of a block`() {
        assertThat(wrapMarkdown("aaa bbb ccc", width = 7)).containsExactly("aaa bbb", "ccc")
        assertThat(wrapMarkdown("aaa bbb ccc", width = 6)).containsExactly("aaa", "bbb", "ccc")
        assertThat(wrapMarkdown("aa bb - cc", width = 5)).containsExactly("aa", "bb -", "cc")
        assertThat(wrapMarkdown("  aa bb cc", width = 7, indent = "    ")).containsExactly("  aa bb", "    cc")
        assertThat(wrapMarkdown("aa bb cc dd", width = 8, indent = "  ")).containsExactly("aa bb cc", "  dd")
        assertThat(wrapMarkdown("aaaaaaaaaa bb", width = 5)).containsExactly("aaaaaaaaaa", "bb")
    }

    @Test
    fun `the lines of a passage keep their numbers in every detector`() {
        val passage = Passage(TextKind.MESSAGE, "a.kt", 10, listOf("first line", "uses a footgun", "quietly"))
        val context = WritingContext(AvoidedWords(mapOf("footgun" to "the mistake")))

        assertThat(found("no-avoided-words-in-messages", listOf(passage), context)).containsExactly(11)
        assertThat(found("no-magic-adverbs", listOf(passage))).containsExactly(12)
        assertThat(
            found("no-typographic-characters", listOf(passage.copy(lines = listOf("a", "b \u2014 c"))))
        ).containsExactly(11)
        assertThat(
            found(
                "sentence-within-word-limit",
                listOf(
                    passage.copy(
                        lines =
                            listOf(
                                "a.",
                                (1..35).joinToString(
                                    " "
                                ) {
                                    "w"
                                }
                            )
                    )
                )
            )
        ).isEmpty()
        assertThat(
            found(
                "sentence-within-word-limit",
                listOf(
                    passage.copy(
                        lines =
                            listOf(
                                "a.",
                                (1..36).joinToString(" ") {
                                    "w"
                                }
                            )
                    )
                )
            )
        ).containsExactly(11)
    }

    @Test
    fun `paragraphs and items that a blank line separates are passages of their own`() {
        val passages = Sources.markdown("a.md", "One.\n\nTwo.\n- a\n\n- b".lines())

        assertThat(passages.map { it.line to it.lines }).containsExactly(
            1 to listOf("One."),
            3 to listOf("Two."),
            4 to listOf("a"),
            6 to listOf("b")
        )
        assertThat(Prose.sentences(listOf("a", "", "", "b"), 1).map { it.text to it.line }).containsExactly(
            "a" to 1,
            "b" to 4
        )
        assertThat(Prose.clean(listOf("a `b", "c", "d` e", "f"), values = false)).containsExactly("a X", "", " e", "f")
    }

    @Test
    fun `a command starts a line or follows a separator`() {
        val file =
            SourceFile(
                "a.sh",
                Languages.byId("shell")!!,
                "run echo \"Not a message here\"\nx; echo \"A message here\"\n"
            )
        val later = SourceFile("b.sh", Languages.byId("shell")!!, "set -e\necho \"A message here\"\n")

        assertThat(Sources.messages(file).map { it.line to it.lines.single() }).containsExactly(2 to "A message here")
        assertThat(Sources.messages(later).map { it.line }).containsExactly(2)
    }

    @Test
    fun `a command starts after the pattern of a case clause, and none starts in the pattern`() {
        val file =
            SourceFile(
                "mac/common.sh",
                Languages.byId("shell")!!,
                $$"message() {\n    case $1 in\n        usage) printf '%s' 'Usage: sudo mac/agent.sh [--print]' ;;\n" +
                    "        echo | busy) printf '%s' \"Another run did not end in time\" ;;&\n" +
                    "        (late) printf '%s' 'The run ended late' ;;\n    esac\n}\n" +
                    $$"case $x in a) echo 'The first clause' ;; b) echo 'The second clause' ;; esac\n"
            )

        assertThat(Sources.messages(file).map { it.line to it.lines.single() }).containsExactly(
            3 to "Usage: sudo mac/agent.sh [--print]",
            4 to "Another run did not end in time",
            5 to "The run ended late",
            8 to "The first clause",
            8 to "The second clause"
        )
    }

    @Test
    fun `a message of a command in a substitution of another message is a message of its own`() {
        val settings = MessageSettings.of(Config(Toml.parse("[messages]\ncommands = ['log']\n")))
        val file =
            SourceFile(
                "bin/backup.sh",
                Languages.byId("shell")!!,
                $$"log \"$(printf 'Backed up %s files' \"$n\")\"\nlog \"Kept $(wc -l <f) lines\"\n"
            )

        assertThat(Sources.messages(file, settings).map { it.line to it.lines.single() }).containsExactly(
            1 to $$"$(printf 'Backed up %s files' \"$n\")",
            1 to "Backed up %s files",
            2 to "Kept $(wc -l <f) lines"
        )
    }

    @Test
    fun `a template is one message with its interpolations as written`() {
        val kotlin =
            SourceFile(
                "a.kt",
                Languages.byId("kotlin")!!,
                "fun f(p: String) {\n" +
                    $$"    error(\"Cannot read ${p.trim()}: ${if (p.isEmpty()) \"none\" else \"some\"} left.\")\n}\n"
            )
        val shell = SourceFile("b.sh", Languages.byId("shell")!!, "echo \"Read $(wc -l < \"f\") lines.\"\n")

        assertThat(Sources.messages(kotlin).map { it.line to it.lines.single() })
            .containsExactly(2 to $$"Cannot read ${p.trim()}: ${if (p.isEmpty()) \"none\" else \"some\"} left.")
        assertThat(Sources.messages(shell).map { it.lines.single() }).containsExactly("Read $(wc -l < \"f\") lines.")
    }

    @Test
    fun `an f-string is one message as written, with the code of its fields`() {
        val text = "Read {len(xs)} of {', '.join(xs)} files."
        val file = SourceFile("a.py", Languages.byId("python")!!, "print(f\"$text\")\n")

        assertThat(Sources.messages(file).map { it.lines.single() }).containsExactly(text)
    }

    @Test
    fun `the strings of a command in a substitution end at the bracket that closes the substitution`() {
        fun messages(text: String) =
            Sources.messages(SourceFile("a.sh", Languages.byId("shell")!!, text)).map { it.lines.joinToString("\n") }

        assertThat(messages($$"cat <<EOF\nVersion $(echo \"$v\") is the one we need\nEOF\n")).isEmpty()
        assertThat(messages("x=\"$(echo a) is the rest of the line\"\n")).isEmpty()
        assertThat(messages("(echo \"Read the docs now\") > \"the output file\"\n"))
            .containsExactly("Read the docs now")
        assertThat(messages("echo \"Version $(cat VERSION) is the one we need\"\n"))
            .containsExactly("Version $(cat VERSION) is the one we need")
    }

    @Test
    fun `a list ends at other text, the proper nouns of the context count, and findings sort by the catalog`() {
        val sentence = listOf(Passage(TextKind.COMMENT, "a.kt", 2, listOf("We utilize the cache for all of them.")))
        val both =
            Writing(
                listOf(rules.getValue("no-inflated-verbs"), rules.getValue("sentence-within-word-limit")),
                WritingContext(maxSentenceWords = 3)
            )

        assertThat(found("no-bold-item-openings", doc("**a** text\n\n- **b**: x\n- c"))).isEmpty()
        assertThat(
            found("no-bold-item-openings", doc("- **a**: x\n- **b**: y\n- **c**: z\n\nText."))
        ).containsExactly(1)
        val gradle = WritingContext(properNouns = setOf("Gradle"))
        assertThat(found("sentence-case-headings", doc("## Using Gradle Locally"), gradle)).isEmpty()
        assertThat(
            both.findings(sentence).map { it.rule }
        ).containsExactly("sentence-within-word-limit", "no-inflated-verbs")
    }

    @Test
    fun `a failed fetch names its reason, and a body without a catalog names none`() {
        fun message(response: Tropes.Response) =
            Tropes { response }
                .fetch()
                .exceptionOrNull()
                ?.message
                .orEmpty()
        val large = Tropes.Response.Body(ByteArray(2_000_001) { 'a'.code.toByte() })

        assertThat(message(Tropes.Response.Failure("HTTP 503"))).contains("HTTP 503", "--tropes=<path>")
        assertThat(message(large)).contains("2000000", "--tropes=<path>")
        assertThat(message(Tropes.Response.Body(" ".toByteArray()))).contains("empty", "--tropes=<path>")
        assertThat(Tropes.unquote("a%4")).isEqualTo("a%4")
    }

    @Test
    fun `the line after a colon starts a sentence, and a repeated sentence keeps its own line`() {
        assertThat(Prose.sentences(listOf("The parts:", "the first part"), 1).map { it.line to it.segment })
            .containsExactly(1 to 0, 2 to 1)
        assertThat(Prose.sentences(listOf("Yes.", "Yes."), 4).map { it.line }).containsExactly(4, 5)
    }

    @Test
    fun `a code block ends a paragraph, and a line of text ends a table of avoided words`() {
        val paragraphs = Sources.markdown("a.md", listOf("First line", "```", "code", "```", "second line"))
        val tables =
            Sources.markdown(
                "a.md",
                listOf("| Avoid | Use |", "|---|---|", "| a | b |", "text", "| Term | Def |", "|---|---|", "| x |")
            )

        assertThat(paragraphs.map { it.line }).containsExactly(1, 5)
        assertThat(tables.map { it.line to it.role }).containsExactly(
            1 to Passage.Role.TABLE,
            3 to Passage.Role.TABLE,
            4 to Passage.Role.TEXT,
            5 to Passage.Role.TABLE,
            7 to Passage.Role.TABLE
        )
    }

    @Test
    fun `a part in parentheses before a heading is no first word, and a range of characters holds its ends`() {
        val heading = Passage(TextKind.DOC, "a.md", 3, listOf("(Draft) Running Tests Locally"), Passage.Role.HEADING)
        val w11 = Writing(listOf(rules.getValue("sentence-case-headings")), WritingContext())
        val title = w11.findings(listOf(heading), Detection.entries.toSet())

        assertThat(title.single().message).contains("Tests, Locally").doesNotContain("Running")
        val arrows = Passage(TextKind.COMMENT, "a.kt", 1, listOf("\u2190 a \u21a8", "\u218f \u21a9"))
        assertThat(found("no-typographic-characters", listOf(arrows))).containsExactly(1, 1)
    }

    @Test
    fun `a list of exactly half bold items and a sentence of exactly the maximum pass`() {
        assertThat(found("no-bold-item-openings", doc("- **a**: x\n- **b**: y\n- c\n- d"))).isEmpty()
        assertThat(found("no-punchy-fragments", doc("One two three four. Five. Six."))).isEmpty()
        assertThat(found("no-punchy-fragments", doc("One two three. Five. Six."))).containsExactly(1)
    }

    @Test
    fun `the checks leave out test data and the files that the configuration excludes`() {
        val checks = WritingChecks(Config(Toml.parse("[writing]\nkinds = ['doc']\n")), dir)

        assertThat(
            listOf("a/fixtures/b.md", "x/__fixtures__/b.md", "go/testdata/b.md", "src/test/resources/b.md").map {
                checks.applies(TextKind.DOC, it)
            }
        ).containsOnly(false)
        assertThat(checks.applies(TextKind.DOC, "docs/b.md")).isTrue()
    }

    @Test
    fun `check-messages reads the files of the request, relative or absolute`() {
        val repository = GitRepository.init(dir.resolve("repo"))
        repository.write("src/A.kt", "fun a() = println(\"Seamlessly started\")\n")
        repository.write("src/B.kt", "fun b() = println(\"Seamlessly stopped\")\n")
        val config = Config(Toml.parse("[comments]\nlanguages = ['kotlin']\n[writing]\nkinds = ['message']\n"))
        val target = CheckTarget.Files(listOf(Path.of("src/A.kt"), repository.root.resolve("src/B.kt")))

        val result = MessageCheck().check(CheckRequest(repository.root, config, target))

        assertThat(result.violations.map { it.path }).containsExactly("src/A.kt", "src/B.kt")
    }

    @Test
    fun `the catalog check reports a writing rule with an unknown detector, an unknown kind, or a missing example`() {
        val plugin = dir.resolve("plugin")
        Files.createDirectories(plugin.resolve("rules"))
        Files.writeString(
            plugin.resolve("rules/writing.toml"),
            "[[rule]]\nid = \"no-typographic-characters\"\ntitle = \"A rule\"\ndetection = \"heuristic\"\n" +
                "detector = \"none\"\n" +
                "kinds = [\"comment\", \"prose\"]\n" +
                "examples = [{ kind = \"doc\", bad = \"a\", good = \"b\" }]\n"
        )

        val violations =
            CatalogCheck(
                Resources(plugin),
                emptyList(),
                emptyList(),
                Languages.all
            ).check(emptyMap()).violations

        assertThat(violations.map { it.message })
            .anyMatch { it.startsWith("no-typographic-characters:") && "none" in it }
            .anyMatch { it.startsWith("no-typographic-characters:") && "prose" in it }
            .anyMatch { it.startsWith("no-typographic-characters:") && "comment" in it }
        assertThat(violations.map { it.path }).anyMatch { it.endsWith("WordsDetector") }
        assertThat(
            WritingRule.of(Catalog.load(Resources(plugin))).single().let {
                it.unknownKinds to
                    it.examples.single().good
            }
        ).isEqualTo(listOf("prose") to "b")
    }

    @Test
    fun `the client of the trope catalog reads the statuses at the edges of success`() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        listOf(200, 299, 300).forEach { status ->
            server.createContext("/$status") { exchange ->
                exchange.sendResponseHeaders(status, 1)
                exchange.responseBody.use { it.write('a'.code) }
            }
        }
        server.start()
        try {
            val base = "http://127.0.0.1:${server.address.port}"

            assertThat(
                listOf(200, 299, 300).map {
                    Tropes.http("$base/$it") is Tropes.Response.Body
                }
            ).containsExactly(true, true, false)
            assertThat((Tropes.http("$base/300") as Tropes.Response.Failure).reason).endsWith("300")
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `the escapes of a data URI decode at the edges of their digits`() {
        assertThat(Tropes.unquote("%0a%Ff%9A%fF%4")).isEqualTo(Tropes.decode(byteArrayOf(10, -1, -102, -1)) + "%4")
        assertThat(Tropes.unquote("%g1%G0%/0%:0%@0%`0")).isEqualTo("%g1%G0%/0%:0%@0%`0")
        assertThat(Tropes.unquote("%41")).isEqualTo("A")
        val full =
            Tropes {
                Tropes.Response.Body(ByteArray(2_000_000) { 'a'.code.toByte() })
            }.fetch().exceptionOrNull()?.message.orEmpty()
        val none =
            Tropes { Tropes.Response.Body("# A\n".toByteArray()) }
                .fetch()
                .exceptionOrNull()
                ?.message
                .orEmpty()
        assertThat(full).doesNotContain("2000000").contains(Tropes.URL)
        assertThat(none).doesNotContain("fetching").contains("--tropes=<path>")
    }

    @Test
    fun `each scope of the patterns reads its own part of a passage`() {
        assertThat(
            found("no-narrowing-denials", doc("Not a framework.\nNot a library.\nJust a jar."))
        ).containsExactly(1)
        assertThat(found("no-imagine-openings", doc("A start\nImagine more."))).isEmpty()
        assertThat(found("no-imagine-openings", doc("Imagine more.\nA start"))).containsExactly(1)
    }

    @Test
    fun `findings on one line follow the order of the catalog, and a problem names the known kinds`() {
        val comment = listOf(Passage(TextKind.COMMENT, "a.kt", 1, listOf("utilize effortlessly")))

        assertThat(
            Writing(
                listOf(rules.getValue("no-inflated-verbs"), rules.getValue("no-magic-adverbs"))
            ).findings(comment).map {
                it.rule
            }
        ).containsExactly("no-magic-adverbs", "no-inflated-verbs")
        assertThat(WritingChecks(Config(Toml.parse("[writing]\nkinds = ['x']\n")), dir).problems.single())
            .contains(TextKind.COMMENT.key, TextKind.MESSAGE.key)
        assertThat(rules.getValue("no-typographic-characters").title).startsWith("Use the typed")
    }

    @Test
    fun `the report takes proper nouns from the documents only, and reads a range without a maximum`() {
        val repository = GitRepository.init(dir.resolve("report"))
        repository.write("src/A.kt", "// Uses Tests Locally here\nfun a() = 1\n")
        repository.write("README.md", "## Running The Tests Locally\n\nThe tests.\n")
        repository.git("add", "-A")
        repository.git("commit", "-q", "--no-verify", "-m", "fix: keep a\n\n- This commit keeps a")

        val findings =
            WritingReport(
                repository.root,
                Config(Toml.parse("[writing]\nconventions = ['sentence-case-headings']\n"))
            ).findings(TextKind.entries.toSet(), null, "HEAD", null, candidates = false)

        assertThat(findings.map { it.rule }).contains("sentence-case-headings", "no-self-announcement")
    }

    @Test
    fun `a rule gives candidates in its candidate kinds, and a table of words to avoid quotes its first column`() {
        val context = WritingContext(AvoidedWords(mapOf("footgun" to "the mistake")))
        val post =
            Sources.markdown(
                "p.md",
                "A footgun.\n\n| Avoid | Use instead |\n|---|---|\n| footgun | the mistake |".lines()
            )
        val writing =
            Writing(
                listOf(rules.getValue("no-avoided-words-in-messages"), rules.getValue("no-figurative-jargon")),
                context
            )

        val all = writing.findings(post.map { it.copy(kind = TextKind.POST) }, Detection.entries.toSet())

        assertThat(all.map { it.rule to it.candidate }).containsExactly(
            "no-avoided-words-in-messages" to true,
            "no-figurative-jargon" to false
        )
        assertThat(
            writing
                .findings(
                    post.map {
                        it.copy(kind = TextKind.POST)
                    }
                ).map { it.rule }
        ).containsExactly("no-figurative-jargon")
        assertThat(post.map { it.role }).containsExactly(Passage.Role.TEXT, Passage.Role.TABLE, Passage.Role.TABLE)
        assertThat(post.last().lines).containsExactly("| X | the mistake |")
        assertThat(WritingRule.exampleKinds(TextKind.REPLY)).containsExactlyInAnyOrder("reply", "post", "doc")
        assertThat(WritingRule.exampleKinds(TextKind.COMMIT)).containsExactly("commit")
    }

    @Test
    fun `a post that relates itself to another pull request announces nothing`() {
        val posts =
            Sources.markdown(
                "p.md",
                "This PR replaces #162.\n\nThis PR is its own test.\n\nThis PR adds a cache.".lines()
            )

        assertThat(found("no-self-announcement", posts.map { it.copy(kind = TextKind.POST) })).containsExactly(5)
    }

    @Test
    fun `the report reads files as texts of a kind`() {
        val repository = GitRepository.init(dir.resolve("texts"))
        repository.write("post.md", "This PR adds a cache.\n")
        repository.write("msg.txt", "fix: keep a\n\n- This commit keeps a\n")
        val report = WritingReport(repository.root, Config.EMPTY)

        assertThat(
            report.texts(TextKind.POST, listOf("post.md"), candidates = false).map { it.rule }
        ).containsExactly("no-self-announcement")
        assertThat(report.texts(TextKind.COMMIT, listOf("msg.txt"), candidates = true).map { it.rule to it.line })
            .containsExactly("no-self-announcement" to 3)
    }

    @Test
    fun `need only is a candidate of no-modal-need, as need takes an object, and need not fails no-stock-phrases`() {
        val passages =
            listOf(
                Passage(TextKind.COMMENT, "a.kt", 1, listOf("The events need only the Kotlin module")),
                Passage(TextKind.COMMENT, "a.kt", 2, listOf("The caller need not close it"))
            )
        val writing =
            Writing(
                listOf(rules.getValue("no-stock-phrases"), rules.getValue("no-modal-need")),
                WritingContext(conventions = setOf("no-stock-phrases"))
            )

        assertThat(writing.findings(passages).map { it.rule to it.line }).containsExactly("no-stock-phrases" to 2)
        assertThat(
            writing.findings(passages, Detection.entries.toSet()).filter { it.candidate }.map {
                it.rule to
                    it.line
            }
        ).containsExactly("no-modal-need" to 1)
    }

    @ParameterizedTest
    @EnumSource(TextKind::class)
    fun `a word that the repository also avoids gives way only to a check that fails on it in the same kind`(
        kind: TextKind
    ) {
        val vocabulary = AvoidedWords(mapOf("effortlessly" to "the fact"))
        val passages = listOf(Passage(kind, "a", 1, listOf("It effortlessly fails.")))
        val writing = listOf(rules.getValue("no-avoided-words-in-messages"), rules.getValue("no-magic-adverbs"))

        val alone = Writing(writing, WritingContext(vocabulary)).findings(passages).map { it.rule }
        val beside =
            Writing(
                writing,
                WritingContext(vocabulary, vocabularyKinds = setOf(kind))
            ).findings(passages).map { it.rule }

        when (kind) {
            TextKind.COMMENT, TextKind.DOC -> {
                assertThat(alone).containsExactly("no-magic-adverbs")
                assertThat(beside).isEmpty()
            }

            TextKind.COMMIT, TextKind.MESSAGE -> {
                assertThat(alone).containsExactly("no-avoided-words-in-messages")
                assertThat(beside).containsExactly("no-avoided-words-in-messages")
            }

            else -> {
                assertThat(alone).containsExactly("no-magic-adverbs")
            }
        }
    }

    @Test
    fun `the text of an HTML line, of a GitHub alert, and of the later columns of a table of avoided words is prose`() {
        val passages =
            doc(
                "<p>The tool works $dash and flushes.</p>\n\n<details><summary>Why $dash now</summary>\n\n" +
                    "> [!NOTE]\n> It works $dash and flushes.\n\n> A quote $dash kept.\n\n" +
                    "| Avoid | Use instead |\n| --- | --- |\n| a $dash b | It works $dash now. |\n\n" +
                    "<!--\nhidden $dash text\n-->\n<pre>\ncode $dash here\n</pre>\n" +
                    "<p>Run <code>a $dash b</code> now.</p>"
            )

        assertThat(found("no-typographic-characters", passages)).containsExactly(1, 3, 6, 12)
    }

    @Test
    fun `an indented code block outside a list is no prose, and an exemption in a code block exempts nothing`() {
        val passages =
            doc("Run the tool:\n\n    a \u2192 b\n    c $dash d\n\n- an item\n\n    more of the item $dash here\n")
        val lines =
            listOf(
                "The tool $dash works.",
                "",
                "```markdown",
                "<!-- code-slop: allow-file no-typographic-characters the rules quote it -->",
                "```"
            )

        assertThat(found("no-typographic-characters", passages)).containsExactly(8)
        assertThat(
            MarkdownExemptions(
                lines,
                ExemptionComment.from(Config.EMPTY, setOf("no-typographic-characters"))
            ).covers("no-typographic-characters", 0)
        ).isFalse()
    }

    @Test
    fun `the long and hooked arrows, the hourglass, and the star are findings, and the symbol of a key passes`() {
        val message =
            Passage(
                TextKind.MESSAGE,
                "a.kt",
                1,
                listOf(
                    "old \u27F6 new \u21AA next \u21B3 child \u2934",
                    "Waiting \u23F3 done \u2B50",
                    "Press \u21E7 \u21B5 \u2318 \u21E5"
                )
            )

        assertThat(found("no-typographic-characters", listOf(message))).containsExactly(1, 1, 1, 1)
        assertThat(found("no-emoji-in-messages", listOf(message))).containsExactly(2, 2)
    }

    @Test
    fun `a phrase matches across a line break and a hyphen, and a character of zero width does not hide a word`() {
        val wrapped =
            doc(
                "The tool serves\nas the entry point, and the logic lives\nin the core.\n\nIt is worth\n" +
                    "noting that it is under\nthe hood a parser.\n\nIt lives\n\nin a paragraph of its own.\n"
            )
        val comment =
            Passage(
                TextKind.COMMENT,
                "a.kt",
                3,
                listOf(
                    "Do the heavy-lifting here.",
                    "It works under-the-hood.",
                    "This load bearing check.",
                    "It qui\u200Betly drops it."
                )
            )
        val vocabulary = WritingContext(AvoidedWords(mapOf("heavy lifting" to "the work")))

        assertThat(
            buildList {
                addAll(found("plain-copula", wrapped))
                addAll(found("plain-location-wording", wrapped))
                addAll(found("no-worth-noting-phrases", wrapped))
                addAll(found("no-figurative-jargon", wrapped))
            }
        ).containsExactly(1, 2, 5, 6)
        assertThat(
            found("no-figurative-jargon", listOf(comment)) + found("no-magic-adverbs", listOf(comment))
        ).containsExactly(3, 4, 5, 6)
        assertThat(
            found("no-avoided-words-in-messages", listOf(comment.copy(kind = TextKind.MESSAGE)), vocabulary)
        ).containsExactly(3)
        assertThat(AvoidedWords(mapOf("quietly" to "the fact")).find("It qui\u200Betly drops")).hasSize(1)
    }
}

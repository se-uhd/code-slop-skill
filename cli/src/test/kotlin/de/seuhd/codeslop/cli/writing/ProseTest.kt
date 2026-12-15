package de.seuhd.codeslop.cli.writing

import de.seuhd.codeslop.cli.catalog.Catalog
import de.seuhd.codeslop.cli.catalog.Profile
import de.seuhd.codeslop.cli.check.ExemptionComment
import de.seuhd.codeslop.cli.checks.comments.CommentExtractor
import de.seuhd.codeslop.cli.checks.comments.CommentGroup
import de.seuhd.codeslop.cli.checks.comments.CommentSyntax
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class ProseTest {
    private val rules =
        WritingRule.of(Catalog.bundled).filter {
            it.id == "no-typographic-characters" ||
                it.id == "sentence-within-word-limit"
        }

    private fun findings(
        path: String,
        language: String,
        text: String
    ): List<String> {
        val file = SourceFile(path, Languages.byId(language)!!, text)
        val syntax = CommentSyntax.from(Profile.bundled.single { it.id == "$language/comments" }.config)
        val groups = CommentExtractor(syntax, ExemptionComment.from(Config.EMPTY, emptySet())).groups(file)
        val passages = Sources.comments(path, groups) + Sources.messages(file)
        return Writing(rules).findings(passages).map { "${it.line} ${it.rule}" }
    }

    private fun words(count: Int) = (1..count).joinToString(" ") { "word" }

    @Test
    fun `a code span, a link target, a URL, a quotation, and a reference count as one word`() {
        val line = "See `a.b()` in [the notes](docs/x.md) at https://example.org/a \"a \u2014 b\", and [Config.load]."

        assertThat(Prose.clean(line)).isEqualTo("See X in the notes at X X, and X.")
        assertThat(Prose.clean("90% of %s")).isEqualTo("90% of %s")
        assertThat(Prose.clean($$"Read ${file.name} with %s and {0}", values = true)).isEqualTo("Read X with X and X")
    }

    @Test
    fun `a sentence ends at a mark before a space, except after an abbreviation, and keeps its line`() {
        val sentences = Prose.sentences(listOf("Reads the file. It then", "parses it! 3 lines? X is set. e.g. not"), 10)

        assertThat(sentences.map { it.text to it.line })
            .containsExactly(
                "Reads the file." to 10,
                "It then parses it!" to 10,
                "3 lines?" to 11,
                "X is set." to 11,
                "e.g. not" to 11
            )
        assertThat(Prose.sentences(listOf("Use e.g. a cache, i.e. a map, etc. now."), 1)).hasSize(1)
    }

    @Test
    fun `a blank line, a list item, a tag, and a line after a colon start a new paragraph`() {
        val sentences =
            Prose.sentences(listOf("The checks:", "- the tests", "- the comments", "", "@param x the value", "Next"), 1)

        assertThat(sentences.map { it.text to it.segment })
            .containsExactly("The checks:" to 0, "the tests" to 1, "the comments" to 2, "@param x the value Next" to 3)
        assertThat(sentences.first().words).containsExactly("The", "checks:")
        assertThat(Sentence("a - b", 1, 0).words).containsExactly("a", "b")
    }

    @Test
    fun `a quotation or a code span that spans lines is one word on the line that opens it`() {
        val lines = listOf("as in \"I don't", "know.\" Then `a", "b` ok", "one ` and \" stray")

        assertThat(
            Prose.clean(lines, values = false)
        ).containsExactly("as in X", ". Then X", " ok", "one ` and \" stray")
        assertThat(Prose.clean(listOf("a `b", "`c d", "e"), values = false)).containsExactly("a X", "c d", "e")
        assertThat(Prose.clean(listOf("a \"b", "", "c\" d"), values = false)).containsExactly("a \"b", "", "c\" d")
    }

    @Test
    fun `a mark of inches does not open a quotation, and the quotation after it stays one word`() {
        val lines = listOf("The screen is 12\" wide.", "The tool works \u2014 and flushes \"the cache\".")

        assertThat(Prose.clean(lines, values = false))
            .containsExactly("The screen is 12\" wide.", "The tool works \u2014 and flushes X.")
        assertThat(Prose.clean("It is 3\" or \"4\" long.")).isEqualTo("It is 3\" or X long.")
        assertThat(
            Prose.clean("- \"\u201cSmart\u201d and \"quotes\" that you\u2019d type\" here")
        ).isEqualTo("- X here")
        assertThat(Prose.clean("a \" b and c\"d")).isEqualTo("a \" b and c\"d")
        assertThat(Prose.clean("prefixed by \"> \", so")).isEqualTo("prefixed by X, so")
    }

    @Test
    fun `a sentence ends after a URL, after a quotation that ends with a mark, and after etc before a capital`() {
        fun texts(vararg lines: String) =
            Prose.sentences(Prose.clean(lines.toList(), values = false), 1).map { it.text }

        assertThat(texts("Read https://example.com/spec.html. Then parse (https://example.com/a).", "Done."))
            .containsExactly("Read X.", "Then parse (X).", "Done.")
        assertThat(
            texts("It prints \"the file is empty.\" The lexer reads.")
        ).containsExactly("It prints X.", "The lexer reads.")
        assertThat(texts("It reads JSON, YAML, etc. The writer prints it, etc. and more."))
            .containsExactly("It reads JSON, YAML, etc.", "The writer prints it, etc. and more.")
    }

    @Test
    fun `a row of a table and the line after it start a paragraph, and a message breaks at its line breaks`() {
        val usage =
            listOf(
                "Usage: tool [--force] FILE",
                "  --force   overwrite the file",
                "  FILE      the file",
                "A sentence."
            )

        assertThat(Prose.sentences(usage, 1).map { it.text to it.segment })
            .containsExactly(
                "Usage: tool [--force] FILE" to 0,
                "--force   overwrite the file" to 1,
                "FILE      the file" to 2,
                "A sentence." to 3
            )
        assertThat(Prose.sentences(listOf("It ends.  The next one", "wraps"), 1)).hasSize(2)
        assertThat(
            Prose.sentences(listOf("Usage: tool\\n  -f  force\\nmore"), 4, escapes = true).map {
                it.line to
                    it.text
            }
        ).containsExactly(4 to "Usage: tool", 4 to "-f  force", 4 to "more")
        assertThat(Prose.sentences(listOf("a\\nb"), 1).map { it.text }).containsExactly("a\\nb")
    }

    @Test
    fun `a code block, a table of options, and a commented-out declaration of a comment are no prose`() {
        val kotlin =
            "// Usage: tool [--force] FILE\n//   --force   ${words(20)}\n//   FILE      ${words(20)}\nfun a() = 1\n\n" +
                "// val x = listOf(${words(20)},\n//     ${words(20)})\nfun b() = 2\n\n" +
                "/**\n * Prints the tree.\n *\n *     root \u2192 other\n *     ${words(
                    40
                )}\n *\n * ```\n * a \u2014 b\n * ```\n" +
                " * ~~~\n * ${words(40)}\n * ~~~\n */\nfun c() = 3\n\n" +
                "// ${words(40)}\nfun d() = 4\n\n" +
                "/**\n * @param x ${words(10)}\n *     ${words(30)}\n */\nfun e(x: Int) = x\n\n" +
                "// The map {\n// }\nfun f() = 6\n"
        val go = "// Package g prints trees.\n//\n// Output:\n//\n//\troot \u2192 child\n//\t${words(40)}\npackage g\n"
        val shell =
            "# Usage: run.sh [--test]\n#   --test  ${words(
                20
            )}\n#           ${words(20)}\n#   FILE    ${words(20)}\n#\n" +
                "# ${words(20)}\n# ${words(20)}.\n"
        val message = "fun main() {\n    println(\"Usage: tool\\n  --force   ${words(
            20
        )}\\n  FILE   ${words(20)}\")\n}\n"

        assertThat(
            findings("A.kt", "kotlin", kotlin)
        ).containsExactly("25 sentence-within-word-limit", "29 sentence-within-word-limit")
        assertThat(findings("g.go", "go", go)).isEmpty()
        assertThat(findings("run.sh", "shell", shell)).containsExactly("6 sentence-within-word-limit")
        assertThat(findings("M.kt", "kotlin", message)).isEmpty()
    }

    @Test
    fun `a doc comment starts at the line of its text, and a commit message ends before its trailers`() {
        val file = SourceFile("A.kt", Languages.byId("kotlin")!!, "val a = 1\n/**\n *\n * The text.\n */\nval b = 2\n")
        val groups = CommentExtractor(CommentSyntax.NONE, ExemptionComment.from(Config.EMPTY, emptySet())).groups(file)

        assertThat(Sources.comments("A.kt", groups).map { it.line }).containsExactly(4)
        assertThat(Sources.commit("c", "fix: a\n\n- b\n\nCo-Authored-By: A <a@example.org>\n\n").map { it.lines })
            .containsExactly(listOf("a"), listOf("b"))
    }

    @Test
    fun `a table row and a quotation do not hold sentences, and a message cleans its placeholders`() {
        assertThat(Passage(TextKind.DOC, "a.md", 1, listOf("| a. B |"), Passage.Role.TABLE).sentences).isEmpty()
        assertThat(Passage(TextKind.DOC, "a.md", 1, listOf("a. B"), Passage.Role.QUOTE).sentences).isEmpty()
        assertThat(Passage(TextKind.MESSAGE, "a.kt", 1, listOf("Read %s")).prose).containsExactly("Read X")
        assertThat(Passage(TextKind.COMMENT, "a.kt", 1, listOf("Read %s")).prose).containsExactly("Read %s")
    }

    @Test
    fun `the kinds of text have their keys, and a finding prints its place and message`() {
        assertThat(TextKind.entries.map { TextKind.of(it.key) }).containsExactlyElementsOf(TextKind.entries)
        assertThat(TextKind.of("name")).isNull()
        assertThat(
            WritingFinding("no-typographic-characters", "a.md", 3, "uses X").toString()
        ).isEqualTo("a.md:3: uses X")
    }

    @Test
    fun `the blocks of a Markdown file have their roles and lines, without front matter and code`() {
        val text =
            """
            ---
            paths: a
            ---
            # Title

            A paragraph
            that wraps.
            - an item
              that wraps
            1. a number
            | a | b |
            |---|---|
            > a quote
            <!-- a comment -->
            [a]: https://example.org
            ```
            code
            ```
            After the code.
            """.trimIndent()

        val passages = Sources.markdown("a.md", text.lines())

        assertThat(passages.map { Triple(it.role, it.line, it.lines) })
            .containsExactly(
                Triple(Passage.Role.TITLE, 4, listOf("Title")),
                Triple(Passage.Role.TEXT, 6, listOf("A paragraph", "that wraps.")),
                Triple(Passage.Role.ITEM, 8, listOf("an item", "that wraps")),
                Triple(Passage.Role.ITEM, 10, listOf("a number")),
                Triple(Passage.Role.TABLE, 11, listOf("| a | b |")),
                Triple(Passage.Role.QUOTE, 13, listOf("a quote")),
                Triple(Passage.Role.TEXT, 19, listOf("After the code."))
            )
    }

    @Test
    fun `a commit message gives its subject without the type and its bullets without the trailers`() {
        val message =
            "feat(cli)!: add the glossary\n\n- Add the command\n  that lists\n\nA paragraph.\n# a comment\n\n" +
                "Co-Authored-By: A <a@example.org>\n# ------------------------ >8\ndiff"

        val passages = Sources.commit("commit abc", message)

        assertThat(passages.map { Triple(it.line, it.role, it.lines) })
            .containsExactly(
                Triple(1, Passage.Role.TEXT, listOf("add the glossary")),
                Triple(3, Passage.Role.ITEM, listOf("Add the command", "that lists")),
                Triple(6, Passage.Role.TEXT, listOf("A paragraph."))
            )
        assertThat(Sources.commit("c", "")).isEmpty()
        assertThat(
            Sources.commit("c", "fix: a\n\nNote: a fact").map {
                it.lines
            }
        ).containsExactly(listOf("a"), listOf("Note: a fact"))
        assertThat(
            Sources
                .commit(
                    "c",
                    "fix: a\n\nNote: it seamlessly works.\nCo-Authored-By: A <a@example.org>\n"
                ).map { it.lines }
        ).containsExactly(listOf("a"), listOf("Note: it seamlessly works."))
        assertThat(
            Sources
                .commit(
                    "c",
                    "fix: a\n\nReviewed-by: B <b@x.org>\nRefs: #12\nReviewer: B <b@x.org>\nSee: https://x.org/a\n"
                ).map { it.lines }
        ).containsExactly(listOf("a"))
    }

    @Test
    fun `a comment group loses its directives and exemption comments, and an empty one is no passage`() {
        val group =
            CommentGroup(
                line = 3,
                endLine = 5,
                kind = CommentGroup.Kind.LINE,
                lines = listOf("noinspection X", "The text", "code-slop: allow no-typographic-characters a reason"),
                trailing = false,
                directives = listOf(true, false, false),
                exemptions = listOf(false, false, true)
            )
        val empty = group.copy(lines = listOf("noinspection X"), directives = listOf(true), exemptions = listOf(false))

        assertThat(Sources.comments("a.kt", listOf(group, empty)).map { it.line to it.lines })
            .containsExactly(3 to listOf("", "The text", ""))
    }

    @Test
    fun `the messages of a file are the strings of the calls and commands of its profile`() {
        val kotlin =
            SourceFile(
                "Main.kt",
                Languages.byId("kotlin")!!,
                "fun f() {\n    println(\"Read the file\")\n    require(x) { \"The value is missing\" }\n" +
                    "    val s = \"Not a message\"\n    error(\"%s\")\n    Violation(path, 1, \"The extra call\")\n}\n"
            )
        val shell =
            SourceFile(
                "run.sh",
                Languages.byId("shell")!!,
                "echo \"Built the jar\"\nx=\"not printed\"\nif a; then printf 'Done now'; fi\n"
            )

        assertThat(Sources.messages(kotlin).map { it.line to it.lines.single() })
            .containsExactly(2 to "Read the file", 3 to "The value is missing")
        assertThat(
            Sources.messages(kotlin, MessageSettings.NONE.copy(calls = listOf(Regex("Violation")))).map {
                it.lines.single()
            }
        ).contains("The extra call")
        assertThat(Sources.messages(shell).map { it.lines.single() }).containsExactly("Built the jar", "Done now")
    }
}

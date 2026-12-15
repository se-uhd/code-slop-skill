package de.seuhd.codeslop.cli.glossary

import de.seuhd.codeslop.cli.check.CheckRequest
import de.seuhd.codeslop.cli.check.CheckTarget
import de.seuhd.codeslop.cli.checks.MarkdownCheck
import de.seuhd.codeslop.cli.checks.testing.GitRepository
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import de.seuhd.codeslop.cli.writing.LayerRules
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/** Edge cases of the glossary and of the ai-slop layer files that the other tests do not cover. */
class GlossaryEdgesTest {
    @TempDir
    private lateinit var dir: Path

    @Test
    fun `a table needs its separator, and the column of the replacement follows its header`() {
        val glossary =
            Glossary(
                "G.md",
                "<!-- a comment -->\n# Glossary\n\nThe scope.\n\n## Words\n\n" +
                    "| Term | Definition |\n| a | b |\n| c | d |\n\n" +
                    "| Avoid | Scope | Use instead |\n|---|---|---|\n| old,, x | For a part. | new |\n"
            )

        assertThat(glossary.scope).isEqualTo("The scope.")
        assertThat(glossary.concepts).isEmpty()
        assertThat(glossary.avoided.single().let { Triple(it.words, it.instead, it.scope) })
            .isEqualTo(Triple(listOf("old", "x"), "new", "For a part."))
        assertThat(Glossary.names("a / (b, ) / c")).isEqualTo("a" to listOf("c", "b"))
    }

    @Test
    fun `a use of an avoided word names the row of the glossary, and an identifier keeps its path and line`() {
        val glossary =
            Glossary(
                "G.md",
                "# G\n\n## Avoid\n\n| Avoid | Use instead | Scope |\n|---|---|---|\n| widget | part | Retired |\n" +
                    "| gadget | tool | For the screen |\n"
            )
        val terms = Terms(Config.EMPTY)
        terms.add("a.md", "The widget and the gadget.\n")
        terms.add("B.kt", "\nval cacheKey = 1\n")

        val result = GlossaryCheck(glossary, terms).check()

        val violation = result.violations.single()
        assertThat(violation.path to violation.line).isEqualTo("a.md" to 1)
        assertThat(violation.message).contains("\"widget\"", "G.md:7", "part")
        assertThat(result.notes).anyMatch { it.startsWith("a.md:1: ") && "\"gadget\"" in it && "G.md:8" in it }
        assertThat(terms.identifiers.map { Triple(it.path, it.line, it.words) })
            .contains(Triple("B.kt", 2, listOf("cache", "key")))
    }

    @Test
    fun `a phrase with the head noun of a term needs the minimum of uses, and a stopword is no such phrase`() {
        val glossary =
            Glossary(
                "G.md",
                "# G\n\n## Terms\n\n| Term | Definition | Code | Source |\n|---|---|---|---|\n" +
                    "| code review | review of a change by a person other than its author | | |\n"
            )
        val terms = Terms(Config.EMPTY)
        terms.add("a.md", "A peer review is long, and the review ends.\nA peer review starts the review.\n")

        val notes = GlossaryCheck(glossary, terms, minUses = 2).check().notes

        assertThat(notes).anyMatch {
            it.startsWith("a.md:1: ") && "\"peer review\" (2 uses)" in it && "\"code review\"" in it && "G.md:7" in it
        }
        assertThat(notes).noneMatch { "\"the review\"" in it }
    }

    @Test
    fun `a defect names its line and its detail, and a definition with its own term is no circle with itself`() {
        val glossary =
            Glossary(
                "G.md",
                "# G\n\n## A\n\n| Term | Definition | Code | Source |\n|---|---|---|---|\n| cup | cup of a cup | | |\n"
            )

        val defects = Definitions.defects(glossary)

        assertThat(
            defects.map {
                Triple(it.kind, it.line, it.detail.isNotBlank())
            }
        ).containsExactly(Triple("own-term", 7, true))
    }

    @Test
    fun `the terms keep the lines of a passage, read three words as prose, and drop the directives of a language`() {
        val terms = Terms(Config.EMPTY)
        terms.add("a.md", "# Title\n\nOne line\nanother line\n")
        terms.add("B.kt", "// noinspection SpellCheckingInspection\n// The comment text\nval s = \"Read the file\"\n")
        terms.add("c.unknown", "nothing")

        assertThat(terms.lines.map { Triple(it.path, it.line, it.text) })
            .contains(
                Triple("a.md", 3, "One line"),
                Triple("a.md", 4, "another line"),
                Triple("B.kt", 2, "The comment text")
            ).contains(Triple("B.kt", 3, "Read the file"))
            .noneMatch { "noinspection" in it.third }
        assertThat(terms.identifiers.map { it.path }).doesNotContain("c.unknown")
    }

    @Test
    fun `a template is one line of prose as written, and the names in its interpolations are identifiers`() {
        val terms = Terms(Config.EMPTY)
        terms.add("B.kt", $$"val s = \"Read the ${file.name} of ${if (a) \"the owner\" else \"a guest\"} now\"\n")

        assertThat(terms.lines.map { it.text })
            .containsExactly($$"Read the ${file.name} of ${if (a) \"the owner\" else \"a guest\"} now")
        assertThat(terms.identifiers.map { it.name }).contains("file", "name")
    }

    @Test
    fun `an f-string is one line of prose as written, and the names in its fields are identifiers`() {
        val terms = Terms(Config.EMPTY)
        terms.add("tool.py", "print(f\"Read the {path.name} of {owner!r} now\")\n")

        assertThat(terms.lines.map { it.text }).containsExactly("Read the {path.name} of {owner!r} now")
        assertThat(terms.identifiers.map { it.name }).contains("path", "name", "owner")
    }

    @Test
    fun `the body of a heredoc is one line of prose as written, with its substitutions`() {
        val terms = Terms(Config.EMPTY)
        val body = $$"Usage: tool reads $(basename \"$f\") once\n"
        terms.add("tool.sh", "cat <<EOF\n${body}EOF\ncat <<'EOF'\nThe plain body\nEOF\n")

        assertThat(terms.lines.map { it.text }).containsExactly(body, "The plain body\n")
        assertThat(terms.identifiers.map { it.name }).contains("basename")
    }

    @Test
    fun `the command leaves out generated files, and a layer ends its last rule at the end of the file`() {
        val repository = GitRepository.init(dir.resolve("repo"))
        repository.write("build/Gen.kt", "class ExemptionComment\n// an exemption comment\n// an exemption comment\n")
        repository.write("README.md", "An exemption comment.\n\nAn exemption comment.\n")
        repository.write("src/Cache.kt", "class CacheEntry\n// a cache entry\n// a cache entry\n")

        val table =
            GlossaryCommand(
                repository.root,
                Config.EMPTY
            ).run(check = false, glossaryPath = null, exclude = emptyList(), minUses = 2)

        assertThat(table.notes.drop(1)).allMatch { "exemption comment" !in it }
        assertThat(table.notes.drop(1)).anyMatch { "cache entry" in it }
        val rules = LayerRules.parse("## Words\n\n- **Plain** (`G.plain`). Use plain words.\n  More text.")
        assertThat(rules.single().let { Triple(it.title, it.section, it.text) })
            .isEqualTo(Triple("Plain", "Words", listOf("Use plain words.", "  More text.")))
    }

    @Test
    fun `reads each line of a comment at its line, without the lines that an exemption comment exempts`() {
        val terms = Terms(Config.EMPTY)
        val text =
            "// code-slop: allow no-avoided-words-in-comments the comment quotes an old name\n/* a stale entry\n" +
                " * a stale key */\nval a = 1\n\n// a cache entry\n// a cache key\nval b = 2\n"

        terms.add("A.kt", text)

        assertThat(terms.lines.map { it.line to it.text }).containsExactly(6 to "a cache entry", 7 to "a cache key")
    }

    @Test
    fun `reads a string literal of production code as prose from three words of two letters or more`() {
        val terms = Terms(Config.EMPTY)

        terms.add("App.kt", "val a = \"the big cart\"\nval b = \"a big cart\"\nval c = \"x1 y2 z3\"\n")

        assertThat(terms.lines.map { it.line to it.text }).containsExactly(1 to "the big cart")
    }

    @Test
    fun `the command reads a script without an extension by its shebang, and leaves out a generated one`() {
        val repository = GitRepository.init(dir.resolve("scripts"))
        repository.write("bin/notify", "#!/usr/bin/env bash\n# a cache entry\nCACHE_ENTRY=1\n# a cache entry\n")
        repository.write(".venv/bin/pip", "#!/usr/bin/env python3\n# a stale entry\n# a stale entry\nSTALE_ENTRY = 1\n")
        repository.write("bin/README", "a stale entry\n\na stale entry\n")

        val table =
            GlossaryCommand(
                repository.root,
                Config.EMPTY
            ).run(check = false, glossaryPath = null, exclude = emptyList(), minUses = 2)

        assertThat(table.notes.drop(1)).anyMatch { "cache entry" in it }.noneMatch { "stale entry" in it }
    }

    @Test
    fun `an abbreviation does not end a sentence, a term in a longer term is no use, and a lowercase article counts`() {
        val glossary =
            Glossary(
                "GLOSSARY.md",
                "# G\n\n## A\n\n| Term | Definition | Code | Source |\n|---|---|---|---|\n" +
                    "| cache | a store that holds the parsed files | | |\n" +
                    "| check | rule, e.g. no-avoided-words-in-comments, that the build runs on each file | | |\n" +
                    "| tag | label of a release tag that names one version | | |\n" +
                    "| release tag | tag of Git that marks a release. Note: The builds read it. | | |\n"
            )

        assertThat(Definitions.defects(glossary).map { it.kind to it.term })
            .containsExactly("article" to "cache", "mutual" to "tag / release tag")
        assertThat(
            Definitions.statement("one, i.e. two. `Three` More")
        ).isEqualTo("one, i.e. two. More" to "one, i.e. two.")
    }

    @Test
    fun `the glossary check skips quotations and exempted lines, and the avoided words leave the glossary its words`() {
        val repository = GitRepository.init(dir.resolve("repo"))
        repository.write(
            "GLOSSARY.md",
            "# G\n\nThis glossary covers the docs.\n\n## A\n\n" +
                "| Term | Definition | Code | Source |\n|---|---|---|---|\n" +
                "| check | rule that the build runs. Note: Older documents call a check a gate. | | |\n\n" +
                "## Vocabulary to avoid\n\n| Avoid | Use instead | Scope and reason |\n|---|---|---|\n" +
                "| gate | check | Retired. |\n"
        )
        repository.write(
            "docs/notes.md",
            "# Notes\n\nThe user wrote \"the gate is closed\".\n\n> The gate of the old tool failed.\n\n" +
                "<!-- code-slop: allow no-avoided-words-in-markdown the table quotes the words of the old tool -->\n" +
                "| Old | New |\n| --- | --- |\n" +
                "| gate | check |\n\nThe gate fails.\n"
        )
        repository.write(
            "src/A.kt",
            "// code-slop: allow no-avoided-words-in-comments the comment names the old tool\n" +
                "// The gate of the tool.\nfun a() = 1\n"
        )
        val config =
            Config(Toml.parse("[vocabulary]\nglossary = \"GLOSSARY.md\"\n[comments]\nlanguages = [\"kotlin\"]\n"))

        val glossary =
            GlossaryCommand(
                repository.root,
                config
            ).run(check = true, glossaryPath = null, exclude = emptyList(), minUses = 2)
        val markdown = MarkdownCheck().check(CheckRequest(repository.root, config, CheckTarget.Files(emptyList())))

        assertThat(glossary.violations.map { "${it.path}:${it.line}" }).containsExactly("docs/notes.md:12")
        assertThat(
            markdown.violations.map {
                "${it.path}:${it.line}"
            }
        ).containsExactly("docs/notes.md:3", "docs/notes.md:5", "docs/notes.md:12")
    }
}

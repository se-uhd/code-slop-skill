package de.seuhd.codeslop.cli.glossary

import de.seuhd.codeslop.cli.check.AvoidedWords
import de.seuhd.codeslop.cli.checks.testing.GitRepository
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import de.seuhd.codeslop.cli.writing.TextKind
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class GlossaryTest {
    @TempDir
    private lateinit var dir: Path

    private val text =
        """
        # Glossary

        This glossary covers the code. `CHANGELOG.md` keeps its terms.

        ## Builds

        | Term | Definition | Code | Source |
        |---|---|---|---|
        | release tag (the tag) / tag | signed git tag that marks a version. | `RELEASE_TAG`, `Tag` | `a.md:1` |
        | bundle | The archive of a bundle. It holds files. | `Bundle` | Proposed, `README.md:3` |
        | test build | not a release build, which a release tag marks. | `build.py` | `README.md:5` |
        | release build | build of a test build with a release tag. | | `README.md:6` |

        ## Vocabulary to avoid

        | Avoid | Use instead | Scope and reason |
        |---|---|---|
        | artifact, *package* (a noun) | bundle | Retired. One name for the archive. |
        | dev build or "test-build" | test build | For a build from uncommitted changes. |
        | Tag | release tag | With a capital T. |
        | bundle | archive | Retired. A defect of the glossary. |
        | a \| b | c | Retired. |
        """.trimIndent()

    private val glossary = Glossary("GLOSSARY.md", text)

    @Test
    fun `the tables give the concepts with their variants and code, and the avoided words with their scope`() {
        assertThat(glossary.scope).isEqualTo("This glossary covers the code. `CHANGELOG.md` keeps its terms.")
        assertThat(
            glossary.concepts
                .map {
                    it.term to it.variants
                }.first()
        ).isEqualTo("release tag" to listOf("tag", "the tag"))
        assertThat(glossary.concepts.first().code).containsExactly("RELEASE_TAG", "Tag")
        assertThat(glossary.concepts.first().source).isEqualTo("`a.md:1`")
        assertThat(glossary.concepts.map { it.section }.distinct()).containsExactly("Builds")
        assertThat(glossary.avoided.map { it.words })
            .containsExactly(
                listOf("artifact", "package"),
                listOf("dev build", "test-build"),
                listOf("Tag"),
                listOf("bundle"),
                listOf("a | b")
            )
        assertThat(
            glossary.avoided.first().let {
                it.instead to it.scope
            }
        ).isEqualTo("bundle" to "Retired. One name for the archive.")
        assertThat(glossary.terms).contains("release tag", "the tag", "bundle")
        assertThat(Glossary.cells("no row")).isNull()
    }

    @Test
    fun `a definition with an article, two sentences, its term, or a negation is a candidate`() {
        val defects = Definitions.defects(glossary).map { it.kind to it.term }

        assertThat(defects)
            .contains(
                "article" to "bundle",
                "sentences" to "bundle",
                "own-term" to "bundle",
                "negative" to "test build"
            ).contains("mutual" to "test build / release build")
            .doesNotContain("article" to "release tag")
        assertThat(Definitions.contains("the tags of a release", "tag")).isTrue()
        assertThat(Definitions.contains("a tagline", "tag")).isFalse()
    }

    @Test
    fun `the check fails on an avoided term and a use in every sense, and lists the candidates`() {
        val terms = Terms(Config.EMPTY)
        terms.add(
            "README.md",
            "# A\n\nThe artifact is a dev build of the release tag.\n\nA dist tag.\n\nThe dist tag.\n"
        )
        terms.add("README.md", "The tag.\n\nThe tag.\n\nA solo tag.\n\nThe dist tag again.\n")
        terms.add("src/Tags.kt", "val distTag = 1\nval getDist = 2\n")
        terms.add(
            "src/Main.kt",
            "class ArtifactStore {\n    val releaseTag = \"the release tag of a build\"\n}\nfun distBundle() = 1\n"
        )
        terms.add("src/MainTest.kt", "val x = \"a long test string here\"\n")
        terms.add("GLOSSARY.md", text)

        val result = GlossaryCheck(glossary, terms, Regex(AvoidedWords.GLOSSARY_SCOPE)).check()

        assertThat(result.violations.map { it.path to it.line }).containsExactlyInAnyOrder(
            "GLOSSARY.md" to 21,
            "README.md" to 3
        )
        assertThat(result.notes)
            .anyMatch { it.startsWith("README.md:3: candidate: uses \"dev build\"") }
            .anyMatch { "identifier ArtifactStore" in it }
            .anyMatch { "\"dist tag\" (3 uses)" in it }
            .noneMatch { "\"the tag\"" in it || "\"solo tag\"" in it }
            .anyMatch { it.startsWith("README.md:5: candidate: \"dist tag\" has 3") }
            .anyMatch { "(own-term)" in it }
            .noneMatch { "a long test string" in it }
        assertThat(
            terms.lines.map { it.text }
        ).contains("the release tag of a build").doesNotContain("a long test string here")
        assertThat(terms.lines.filter { it.path == "src/Main.kt" }.map { it.kind }).containsOnly(TextKind.MESSAGE)
    }

    @Test
    fun `the table lists the compounds of identifiers that the prose uses, and the terms of the glossary`() {
        val terms = Terms(Config.EMPTY)
        terms.add("README.md", "Each exemption comment.\n\nThe exemption comments.\n\nOnce a store key.\n")
        terms.add(
            "src/Exemption.kt",
            "class ExemptionComment\nval exemptionComments = 1\nval store_key = 2\nval getExemption = 3\n"
        )
        terms.add("docs/get.md", "Get exemption.\n\nGet exemption.\n")

        val table = GlossaryCheck(glossary, terms, minUses = 2).terms()

        assertThat(table.map { it.term to it.status }).contains(
            "exemption comment" to "new",
            "release tag" to "term",
            "artifact" to "avoided"
        )
        assertThat(table.map { it.term }).doesNotContain("store key", "exemption comments", "get exemption")
        assertThat(table.first { it.term == "exemption comment" }.let { it.uses to it.identifiers }).isEqualTo(2 to 2)
        assertThat(
            table.first { it.term == "exemption comment" }.let { it.files to it.first }
        ).isEqualTo(2 to "README.md:1")
        assertThat(table.first().toString().split('\t')).hasSize(6)
        assertThat(Terms.split("parseHTTPRequest_v2 my-term")).containsExactly("parse", "http", "request", "my", "term")
        assertThat(Terms.prose("a b c")).isFalse()
        assertThat(Terms.prose("Read the file now")).isTrue()
    }

    @Test
    fun `the command lists the terms, checks against the glossary, and needs a glossary to check`() {
        val repository = GitRepository.init(dir.resolve("repo"))
        repository.write("README.md", "The artifact.\n")
        repository.write("old/a.md", "The artifact.\n")
        repository.write("GLOSSARY.md", text)
        val config = Config(Toml.parse("[glossary]\nexclude = ['old/**']\n"))
        val command = GlossaryCommand(repository.root, config)

        assertThat(
            command.run(check = true, glossaryPath = null, exclude = emptyList(), minUses = 2).violations.map {
                it.path
            }
        ).contains("README.md")
            .doesNotContain("old/a.md")
        assertThat(
            command
                .run(
                    check = true,
                    glossaryPath = null,
                    exclude = listOf("README.md"),
                    minUses = 2
                ).violations
                .map {
                    it.path
                }
        ).doesNotContain("README.md")
        assertThat(
            command.run(check = false, glossaryPath = null, exclude = emptyList(), minUses = 2).notes.first()
        ).startsWith("term\t")
        assertThat(
            command.run(check = true, glossaryPath = "NONE.md", exclude = emptyList(), minUses = 2).failures
        ).hasSize(1)
        assertThat(
            command.run(check = false, glossaryPath = "NONE.md", exclude = emptyList(), minUses = 2).exitCode
        ).isEqualTo(0)
    }

    @Test
    fun `the avoided words of a repository take the rows of its glossary that avoid a word in every sense`() {
        val repository = GitRepository.init(dir.resolve("repo"))
        repository.write("GLOSSARY.md", text)
        val config =
            Config(Toml.parse("[vocabulary]\nglossary = 'GLOSSARY.md'\n[vocabulary.avoid]\nartifact = 'the bundle'\n"))

        val words = AvoidedWords.forRepository(config, repository.root)

        assertThat(words.avoided).containsOnlyKeys("artifact", "package", "a | b")
        assertThat(words.avoided["artifact"]).isEqualTo("the bundle")
        assertThat(AvoidedWords.forRepository(config, null).avoided).containsOnlyKeys("artifact")
        assertThat(words.find("an artifact list and a packages dir").map { it.word }).containsExactly("artifact")
        val scoped = Config(Toml.parse("[vocabulary]\nglossary = 'GLOSSARY.md'\nglossary-scope = '^For '\n"))
        assertThat(
            AvoidedWords.forRepository(scoped, repository.root).avoided
        ).containsOnlyKeys("dev build", "test-build")
    }

    @Test
    fun `an exempted line of Markdown stays out of the terms, and a word with digits is no word`() {
        val terms = Terms(Config.EMPTY)

        terms.add(
            "docs/a.md",
            "# A\n\n<!-- code-slop: allow no-avoided-words-in-markdown the line quotes the old tool -->\n" +
                "The gate opens.\n\nThe gate closes.\n"
        )

        assertThat(terms.lines.map { it.line }).contains(6).doesNotContain(4)
        assertThat(Terms.prose("ab1 cd2 ef3")).isFalse()
        assertThat(Terms.split("retry42Times")).containsExactly("retry", "times")
    }
}

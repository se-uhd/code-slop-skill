package de.seuhd.codeslop.cli.glossary

import de.seuhd.codeslop.cli.checks.testing.GitRepository
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/** The tables of older glossaries of ai-slop, and the tables that the parser does not read. */
class GlossaryTablesTest {
    @TempDir
    private lateinit var dir: Path

    private val text =
        """
        # Glossary

        The glossary covers the code.

        ## Material

        | Preferred term | Definition | Status | Source |
        |---|---|---|---|
        | course file | The file of a course. | Proposed | `a.md:1` |
        | video | One video of a course. | Documented | `a.md:2` |

        ## Cutting

        | Concept | Definition |
        |---|---|
        | cut list | The cuts of one recording. |

        | Value | Meaning |
        |---|---|
        | `kept` | The range stays. |

        ## Accepted variants

        | Preferred term | Accepted form | When it is appropriate |
        |---|---|---|
        | video | edited video, lecture 02, ... | in reports |
        | slides | set of slides | where a countable noun is needed |
        | Course File | course JSON | in the code |

        ## Identifiers that differ from the preferred term

        | Identifier | Stands for | Why it differs |
        |---|---|---|
        | `segments` | the sentences | A local name. |

        ## Vocabulary to avoid

        | Avoid | Use instead | Scope and reason |
        |---|---|---|
        | plan | cut list | Retired. One name for the cuts. |
        """.trimIndent()

    @Test
    fun `a concept table headed Preferred term or Concept gives its terms, and accepted forms are their variants`() {
        val glossary = Glossary("GLOSSARY.md", text)

        assertThat(glossary.concepts.map { it.term }).containsExactly("course file", "video", "cut list", "slides")
        assertThat(glossary.concepts.first { it.term == "video" }.variants)
            .containsExactly("edited video", "lecture 02")
        assertThat(glossary.concepts.first { it.term == "slides" }.let { it.variants to it.line })
            .isEqualTo(listOf("set of slides") to 27)
        assertThat(glossary.concepts.first { it.term == "course file" }.let { it.definition to it.variants })
            .isEqualTo("The file of a course." to listOf("course JSON"))
        assertThat(glossary.terms).contains("cut list", "edited video", "set of slides")
        assertThat(glossary.avoided.map { it.words }).containsExactly(listOf("plan"))
    }

    @Test
    fun `a table that the parser does not read gives its line and header, and a value table gives none`() {
        val glossary = Glossary("GLOSSARY.md", text)

        assertThat(glossary.skipped.map { it.line to it.header })
            .containsExactly(32 to listOf("Identifier", "Stands for", "Why it differs"))
        assertThat(glossary.skipped.single().toString()).startsWith("GLOSSARY.md:32: ")
        assertThat(Glossary("GLOSSARY.md", "# Glossary\n\n| Term | Definition |\n|---|---|\n").skipped).isEmpty()
    }

    @Test
    fun `the command names the tables that it skips in a glossary of the repository or of the option`() {
        val repository = GitRepository.init(dir.resolve("repo"))
        repository.write("GLOSSARY.md", text)
        repository.write("docs/terms.md", "# Terms\n\n| Word | Note |\n|---|---|\n| a | b |\n")
        val command = GlossaryCommand(repository.root, Config.EMPTY)

        assertThat(command.skipped(null).single())
            .startsWith("GLOSSARY.md:32: ")
            .contains("Identifier | Stands for | Why it differs")
        assertThat(command.skipped("docs/terms.md").map { it.substringBefore(": ") }).containsExactly("docs/terms.md:3")
        assertThat(command.skipped("missing.md")).isEmpty()
        assertThat(
            GlossaryCommand(
                repository.root,
                Config(Toml.parse("[vocabulary]\nglossary = \"docs/terms.md\"\n"))
            ).skipped(null)
        ).singleElement()
            .asString()
            .startsWith("docs/terms.md:3: ")
    }
}

package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.support.finish
import de.seuhd.codeslop.cli.support.isolatedGit
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.readText

/**
 * The citation search of step 2 of the skill `review-documents`: the pattern of its text block with the name of a
 * document, written as the step describes, and the search with `git grep`. Each place keeps its whole path in the C
 * locale and in a UTF-8 locale.
 */
class SkillCitationsTest {
    @TempDir
    lateinit var work: Path

    private val skill: Path =
        Path.of(System.getProperty("user.dir")).parent.resolve("plugins/code-slop/skills/review-documents/SKILL.md")

    private val repository by lazy {
        Repository(work.resolve("repo")).apply {
            write("docs/notes.md", "a document\n")
            write("docs/Ärger/notes.md", "a document in a folder outside ASCII\n")
            write("docs/Ärger.md", "a document with a name outside ASCII\n")
            write("my docs/plan.md", "a document in a folder with a space\n")
            write("index.md", CITING.joinToString("\n", postfix = "\n"))
        }
    }

    private fun name(file: String): String =
        file
            .map { char ->
                when {
                    char == ' ' -> "( |%20)"
                    char.code > ASCII -> "($char|${codes(char)})"
                    char in SPECIAL -> "\\$char"
                    else -> "$char"
                }
            }.joinToString("")

    private fun codes(char: Char): String =
        char.toString().toByteArray().joinToString("") { byte ->
            "%" +
                "%02X".format(byte).map { if (it.isLetter()) "[$it${it.lowercaseChar()}]" else "$it" }.joinToString("")
        }

    private fun places(
        file: String,
        locale: String
    ): List<String> {
        val pattern = checkNotNull(BLOCK.find(skill.readText())).groupValues[1].trim().replace("<name>", name(file))
        val patternFile = Files.writeString(work.resolve("pattern"), "$pattern\n")
        val search = listOf("grep", "--untracked", "-z", "-n", "-o", "-E", "-f", "$patternFile")
        val process = isolatedGit(repository.root, search)
        process.environment().putAll(mapOf("LC_ALL" to locale, "LANG" to locale))
        return process
            .finish(TIMEOUT)
            .output
            .lines()
            .filter {
                it.isNotEmpty()
            }.map { it.replace('\u0000', ':').substringAfter(':') }
    }

    @ParameterizedTest
    @ValueSource(strings = ["C", "en_US.UTF-8"])
    fun `finds the whole path of a citation with percent codes, spaces, and names outside ASCII`(locale: String) {
        assertThat(places("notes.md", locale)).containsExactly(
            "1:(docs/my%20notes.md)",
            "2:(docs/%C3%84rger/notes.md)",
            "4: docs/Ärger/notes.md ",
            "5: <meeting notes.md>",
            "7: docs/notes.md"
        )
        assertThat(places("Ärger.md", locale)).containsExactly("6:(docs/%c3%84rger.md)")
        assertThat(places("plan.md", locale)).containsExactly("3:(<my docs/plan.md>", "8: <my docs/plan.md>")
    }

    private companion object {
        const val TIMEOUT = 60L
        const val ASCII = 127
        const val SPECIAL = ".[]()*+?{}|^$\\"
        val BLOCK = Regex("```text\\n(.*?)```", RegexOption.DOT_MATCHES_ALL)
        val CITING =
            listOf(
                "[a](docs/my%20notes.md)",
                "[b](docs/%C3%84rger/notes.md)",
                "[c](<my docs/plan.md>)",
                "see docs/Ärger/notes.md here",
                "see <meeting notes.md> here",
                "[d](docs/%c3%84rger.md)",
                "if a < b, see docs/notes.md",
                "[e]: <my docs/plan.md>"
            )
    }
}

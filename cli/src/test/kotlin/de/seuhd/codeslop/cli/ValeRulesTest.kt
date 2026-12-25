package de.seuhd.codeslop.cli

import de.seuhd.codeslop.cli.support.finish
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

/**
 * The word limits of `.vale.ini` with the rules of `plugins/code-slop/vale`, on files at and above each limit. The test
 * runs the Vale that `mise which vale` names in the checkout, or without mise the Vale on the `PATH`, in a folder with
 * `.vale.ini` and relative paths, because Vale matches the globs of its sections against the paths that it gets.
 */
class ValeRulesTest {
    @TempDir
    lateinit var work: Path

    private val checkout: Path = Path.of(System.getProperty("user.dir")).parent

    private val vale: String by lazy {
        val which =
            try {
                ProcessBuilder("mise", "which", "vale").directory(checkout.toFile()).finish(TIMEOUT_SECONDS)
            } catch (_: IOException) {
                null
            }
        which
            ?.takeIf { it.code == 0 }
            ?.output
            ?.trim()
            ?.ifEmpty { null } ?: "vale"
    }

    private fun alerts(vararg files: Pair<String, String>): List<String> {
        val styles = checkout.resolve("plugins/code-slop/vale").toString()
        val config = Files.readString(checkout.resolve(".vale.ini")).replace(STYLES_PATH, "StylesPath = $styles")
        Files.writeString(work.resolve(".vale.ini"), config)
        files.forEach { (path, text) ->
            Files.createDirectories(work.resolve(path).parent)
            Files.writeString(work.resolve(path), text)
        }
        val ended =
            ProcessBuilder(listOf(vale, "--output=line") + files.map { it.first })
                .directory(work.toFile())
                .finish(TIMEOUT_SECONDS)
        assertThat(ended.code).describedAs(ended.error).isIn(0, 1)
        return ended.output.lines().filter(String::isNotBlank).map { line ->
            val (path, number, _, rule) = line.split(':', limit = 5)
            "$path:$number $rule"
        }
    }

    @Test
    fun `a README and another document get the word limit of a README, and a decision record gets its own`() {
        val found =
            alerts(
                "README.md" to paragraph(README + 1),
                "docs/sub/README.md" to paragraph(README + 1),
                "docs/adr/001-above.md" to paragraph(ADR + 1),
                "docs/adr/002-at.md" to paragraph(ADR),
                "docs/other.md" to paragraph(README + 1),
                "docs/at.md" to paragraph(README)
            )

        assertThat(found).containsExactlyInAnyOrder(
            "README.md:1 CodeSlop.DocumentWords",
            "docs/sub/README.md:1 CodeSlop.DocumentWords",
            "docs/adr/001-above.md:1 CodeSlop.AdrWords",
            "docs/other.md:1 CodeSlop.DocumentWords"
        )
    }

    @Test
    fun `a list item of the changelog and a table cell of a record have at most 35 words, without nested items`() {
        val changelog =
            "# Changelog\n\n- ${words(ITEM + 1)}\n- ${words(ITEM)}\n- ${words(NESTED)}\n  - ${words(NESTED)}\n\n" +
                "<!-- vale CodeSlop.ListItemWords = NO -->\n\n- ${words(ITEM + 1)}\n"
        val table = "| A | B |\n| --- | --- |\n| ${words(ITEM + 1)} | ${words(ITEM)} |\n"

        val found =
            alerts(
                "CHANGELOG.md" to changelog,
                "docs/adr/001-table.md" to "# Title\n\n$table",
                "docs/table.md" to "# Title\n\n$table"
            )

        assertThat(found).containsExactlyInAnyOrder(
            "CHANGELOG.md:3 CodeSlop.ListItemWords",
            "docs/adr/001-table.md:5 CodeSlop.TableCellWords"
        )
    }

    private companion object {
        const val TIMEOUT_SECONDS = 60L
        const val README = 1666
        const val ADR = 1190
        const val ITEM = 35
        const val NESTED = 20
        val STYLES_PATH = Regex("(?m)^StylesPath = .*$")

        fun words(count: Int): String = List(count) { "word" }.joinToString(" ")

        fun paragraph(count: Int): String = "# Title\n\n${words(count)}\n"
    }
}

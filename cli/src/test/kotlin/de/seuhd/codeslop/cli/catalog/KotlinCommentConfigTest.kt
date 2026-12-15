package de.seuhd.codeslop.cli.catalog

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.yaml.snakeyaml.Yaml
import java.nio.file.Files
import java.nio.file.Path

/**
 * The detekt configuration next to the Kotlin comment profile. The profile lists it as the tool for the rules that
 * detekt checks with ForbiddenComment. Its patterns match each bad example of these rules and no good example.
 */
class KotlinCommentConfigTest {
    private val dir: Path =
        Path.of(System.getProperty("user.dir")).parent.resolve("plugins/code-slop/profiles/kotlin/comments")

    private val patterns: List<Regex> by lazy {
        val config = Yaml().load<Map<*, *>>(Files.readString(dir.resolve("detekt.yml")))
        val forbidden = ((config["style"] as Map<*, *>)["ForbiddenComment"] as Map<*, *>)["comments"] as List<*>
        forbidden.map { Regex((it as Map<*, *>)["value"].toString()) }
    }

    @Test
    fun `the patterns of ForbiddenComment find each bad example of the rules that it checks and no good one`() {
        val profile = Profile.bundled.single { it.id == "kotlin/comments" }
        val entries = profile.config.tables("rule").filter { it.string("tool").orEmpty().contains("ForbiddenComment") }

        assertThat(
            entries.map {
                it.string("id")
            }
        ).containsExactly(
            "no-filler-in-comments",
            "typed-characters-in-comments",
            "no-unfinished-work-marker",
            "name-target-not-position"
        )
        entries.forEach { entry ->
            val bad = entry.string("bad").orEmpty().removePrefix("// ")
            val good = entry.string("good").orEmpty().removePrefix("// ")
            val id = entry.string("id")
            assertThat(patterns).describedAs("the bad example of %s", id).anyMatch { it.containsMatchIn(bad) }
            assertThat(patterns).describedAs("the good example of %s", id).noneMatch { it.containsMatchIn(good) }
            assertThat(entry.string("tool")).contains("detekt.yml")
        }
    }

    @Test
    fun `navigate fails only for a difficulty, and notably and crucially pass as in the general rules of ai-slop`() {
        val filler =
            listOf(
                "ADR-012 the parser navigates the complexity of nested lists",
                "ADR-012 the retry helps navigate these tricky trade-offs",
                "ADR-012 Importantly, the cache holds the prices"
            )
        val plain =
            listOf(
                "ADR-012 the test navigates to the settings menu",
                "ADR-012 the walker navigates the file tree",
                "ADR-012 Notably, the cache holds the prices",
                "ADR-012 Crucially, the lock is held until the commit"
            )

        filler.forEach { comment -> assertThat(patterns).describedAs(comment).anyMatch { it.containsMatchIn(comment) } }
        plain.forEach { comment -> assertThat(patterns).describedAs(comment).noneMatch { it.containsMatchIn(comment) } }
    }
}

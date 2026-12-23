package de.seuhd.codeslop.cli.catalog

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.yaml.snakeyaml.Yaml
import java.nio.file.Files
import java.nio.file.Path

/**
 * The detekt configuration next to the Kotlin comment profile, whose pattern of ForbiddenComment finds the markers of
 * unfinished work in a comment and leaves its wording and its characters to the writing rules of ai-slop (ADR 020).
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
    fun `finds a marker of unfinished work, and no word or character of the prose`() {
        val forbidden = listOf("TODO: read the limit from the configuration", "FIXME: the cache misses the totals")
        val allowed =
            listOf(
                "ADR-012 the cache holds the prices — and the totals",
                "ADR-012 the cache holds the “prices”",
                "ADR-012 the parser navigates the complexity of nested lists",
                "ADR-012 Importantly, the cache holds the prices",
                "ADR-012 a workaround for the bug of the driver, as mentioned above",
                "ADR-012 the walker utilizes the file tree"
            )

        forbidden.forEach { comment ->
            assertThat(patterns).describedAs(comment).anyMatch { it.containsMatchIn(comment) }
        }
        allowed.forEach { comment ->
            assertThat(patterns).describedAs(comment).noneMatch { it.containsMatchIn(comment) }
        }
    }
}

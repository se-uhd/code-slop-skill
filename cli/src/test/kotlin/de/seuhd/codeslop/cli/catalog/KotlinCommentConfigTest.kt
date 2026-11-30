package de.seuhd.codeslop.cli.catalog

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.yaml.snakeyaml.Yaml
import java.nio.file.Files
import java.nio.file.Path

/**
 * The detekt configuration next to the Kotlin comment profile, which the profile names as the tool of the rules that
 * the rule ForbiddenComment of detekt checks. Its patterns find each bad example of these rules and no good one.
 */
class KotlinCommentConfigTest {
    private val dir: Path =
        Path.of(System.getProperty("user.dir")).parent.resolve("plugins/code-slop/profiles/kotlin/comments")

    @Test
    fun `the patterns of ForbiddenComment find each bad example of the rules that it checks and no good one`() {
        val config = Yaml().load<Map<*, *>>(Files.readString(dir.resolve("detekt.yml")))
        val forbidden = ((config["style"] as Map<*, *>)["ForbiddenComment"] as Map<*, *>)["comments"] as List<*>
        val patterns = forbidden.map { Regex((it as Map<*, *>)["value"].toString()) }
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
}

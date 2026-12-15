package de.seuhd.codeslop.cli.config

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.readText

/** A skill that lists the possible paths of the configuration lists those of [Config.FILE_NAMES], in the same order. */
class ConfigPlacesTest {
    private val root: Path = Path.of(System.getProperty("user.dir")).parent

    @Test
    fun `each skill that lists the places of code-slop toml lists every place in the order of the lookup`() {
        val skills =
            Files.list(root.resolve("plugins/code-slop/skills")).use { dirs ->
                dirs
                    .toList()
                    .map { it.resolve("SKILL.md") }
                    .filter { Files.isRegularFile(it) && "`.code-slop.toml`" in it.readText() }
            }

        assertThat(skills).isNotEmpty()
        skills.forEach { skill ->
            val positions = Config.FILE_NAMES.map { skill.readText().indexOf("`$it`") }
            assertThat(positions).describedAs("the places in %s", skill).doesNotContain(-1).isSorted()
        }
    }
}

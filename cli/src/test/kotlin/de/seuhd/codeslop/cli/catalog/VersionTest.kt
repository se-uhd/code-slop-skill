package de.seuhd.codeslop.cli.catalog

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.readText

/** The version of the build is the version of the manifests and of each skill. */
class VersionTest {
    private val root: Path = Path.of(System.getProperty("user.dir")).parent

    private fun version(
        path: String,
        pattern: String
    ): List<String> = Regex(pattern).findAll(root.resolve(path).readText()).map { it.groupValues[1] }.toList()

    @Test
    fun `keeps every version in sync`() {
        val build = version("gradle.properties", """(?m)^version=(\S+)$""").single()
        val skills =
            Files.list(root.resolve("plugins/code-slop/skills")).use { dirs ->
                dirs.toList().filter { Files.isRegularFile(it.resolve("SKILL.md")) }.map {
                    version(root.relativize(it.resolve("SKILL.md")).toString(), """version: "([^"]+)"""").single()
                }
            }

        val versions =
            buildList {
                addAll(version("plugins/code-slop/.claude-plugin/plugin.json", """"version": "([^"]+)""""))
                addAll(version(".claude-plugin/marketplace.json", """"version": "([^"]+)""""))
                addAll(skills)
            }

        assertThat(skills).isNotEmpty()
        assertThat(versions).containsOnly(build)
    }
}

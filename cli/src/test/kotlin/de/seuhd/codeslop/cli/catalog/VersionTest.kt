package de.seuhd.codeslop.cli.catalog

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.readText

/**
 * The build version equals the version in the manifests, in each skill, in the pin example of the README, and in the
 * newest release heading of the changelog, which the release commit adds.
 */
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
                add(version("plugins/code-slop/.claude-plugin/plugin.json", """"version": "([^"]+)"""").single())
                add(version(".claude-plugin/marketplace.json", """"version": "([^"]+)"""").single())
                addAll(skills)
                add(version("README.md", """"http:code-slop-cli" = \{ version = "([^"]+)"""").single())
                add(version("CHANGELOG.md", """(?m)^## \[(?!Unreleased])([^\]]+)] - """).first())
            }

        assertThat(skills).isNotEmpty()
        assertThat(versions).containsOnly(build)
    }
}

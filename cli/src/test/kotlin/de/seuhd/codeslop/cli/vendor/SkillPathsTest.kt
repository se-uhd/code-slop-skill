package de.seuhd.codeslop.cli.vendor

import de.seuhd.codeslop.cli.catalog.Resources
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.support.Repository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.readText

/**
 * Each skill finds its catalog, its jar, and the files of other skills in the plugin and in a consumer. The consumer
 * has the copy that `vendor` writes, in the skills directory of each client or in a directory of its own.
 */
class SkillPathsTest {
    @TempDir
    lateinit var work: Path

    private val plugin: Path = Path.of(System.getProperty("user.dir")).parent.resolve("plugins/code-slop")

    private val skills: List<String> =
        Files.list(plugin.resolve("skills")).use { dirs ->
            dirs
                .toList()
                .filter { Files.isRegularFile(it.resolve("SKILL.md")) }
                .map { it.fileName.toString() }
                .sorted()
        }

    private fun consumer(): Path {
        val repository = Repository(work.resolve("consumer"))
        repository.write("src/test/kotlin/ATest.kt", "class ATest\n")
        repository.commit()
        val vendor = mapOf("skills" to skills, "languages" to listOf("kotlin"), "skills-dir" to DIRS)
        val config = Config(mapOf("vendor" to vendor))
        assertThat(Vendor(repository.root, config, Resources(plugin), "1").write().exitCode)
            .isEqualTo(CheckResult.EXIT_CLEAN)
        return repository.root
    }

    private fun text(skillDir: Path): String = skillDir.resolve("SKILL.md").readText().replace(Regex("\\s+"), " ")

    private fun catalog(skillDir: Path): Path? {
        val lookup = LOOKUP.find(text(skillDir)) ?: return null
        return SPAN
            .findAll(lookup.groupValues[1])
            .map { skillDir.resolve(it.groupValues[1]).normalize() }
            .firstOrNull { Files.isRegularFile(it.resolve(lookup.groupValues[2])) }
    }

    @Test
    fun `each skill finds its catalog in the copy of a consumer and in the plugin`() {
        val root = consumer()
        val readers = skills.filter { LOOKUP.containsMatchIn(text(plugin.resolve("skills/$it"))) }

        val expected = listOf("review-tests", "review-comments", "review-writing", "glossary", "adversarial-review")
        assertThat(readers).containsAll(expected)
        DIRS.flatMap { dir -> readers.map { dir to it } }.forEach { (dir, skill) ->
            assertThat(catalog(root.resolve("$dir/$skill")))
                .describedAs("the catalog of %s in %s of a consumer", skill, dir)
                .isEqualTo(root.resolve(".claude/code-slop/catalog"))
        }
        readers.forEach { skill ->
            assertThat(catalog(plugin.resolve("skills/$skill")))
                .describedAs("the catalog of %s in the plugin", skill)
                .isEqualTo(plugin)
        }
    }

    @Test
    fun `every other path below the directory of a skill exists in the copy of a consumer`() {
        val root = consumer()

        DIRS.flatMap { dir -> skills.map { "$dir/$it" } }.forEach { skill ->
            val dir = root.resolve(skill)
            val outsideLookup = LOOKUP.replace(text(dir), "")
            SPAN.findAll(outsideLookup).map { it.groupValues[1] }.forEach { path ->
                assertThat(dir.resolve(path).normalize()).describedAs("%s in %s", path, skill).exists()
            }
        }
    }

    @Test
    fun `each skill that runs the jar of CODE_SLOP_JAR also takes the directory that holds it`() {
        val runners = skills.filter { "`\$CODE_SLOP_JAR`" in text(plugin.resolve("skills/$it")) }

        assertThat(runners).contains("review-tests", "review-comments", "review-writing", "glossary")
        runners.forEach { skill ->
            assertThat(text(plugin.resolve("skills/$skill")))
                .describedAs(skill)
                .contains("the file in `\$CODE_SLOP_JAR`, or the `code-slop-cli-*.jar` in it when it is a directory")
        }
    }

    private companion object {
        val DIRS = listOf(".claude/skills", ".agents/skills", "tools/agent/skills")
        val LOOKUP = Regex("""catalog is in the first of (.*?) that contains `(rules/[^`]+)`""")
        val SPAN = Regex("""`<skill-dir>/([^`]*)`""")
    }
}

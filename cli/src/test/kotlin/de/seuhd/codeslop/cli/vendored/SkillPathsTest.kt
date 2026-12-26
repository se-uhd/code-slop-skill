package de.seuhd.codeslop.cli.vendored

import de.seuhd.codeslop.cli.catalog.Resources
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.support.InstallLayout
import de.seuhd.codeslop.cli.support.Repository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.readText

/**
 * Each skill finds the plugin folder, its wrapper script, and the files of other skills, both in the plugin and in a
 * consumer. The consumer has the copy that `install-vendored-copy` writes, with the skills in the skills folder of
 * each agentic coding tool or in its own folder, and the rest of the plugin in `[install] plugin-dir`.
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
        val config = InstallLayout.config("skills" to skills, "skills-dir" to DIRS)
        assertThat(VendoredCopy(repository.root, config, Resources(plugin), "1").write().exitCode)
            .isEqualTo(CheckResult.EXIT_CLEAN)
        return repository.root
    }

    private fun text(skillDir: Path): String = skillDir.resolve("SKILL.md").readText().replace(Regex("\\s+"), " ")

    private fun catalog(skillDir: Path): Path? =
        CATALOG.find(text(skillDir))?.let { skillDir.resolve(it.groupValues[1]).normalize() }

    @Test
    fun `each skill finds the plugin folder in the copy of a consumer and in the plugin`() {
        val root = consumer()
        val readers = skills.filter { CATALOG.containsMatchIn(text(plugin.resolve("skills/$it"))) }

        assertThat(readers).contains("review-tests", "review-comments", "review-comments-diff", "review-repo")
        DIRS.flatMap { dir -> readers.map { dir to it } }.forEach { [dir, skill] ->
            assertThat(catalog(root.resolve("$dir/$skill")))
                .describedAs("the plugin folder that %s names in %s of a consumer", skill, dir)
                .isEqualTo(root.resolve(InstallLayout.PLUGIN_DIR))
        }
        readers.forEach { skill ->
            assertThat(catalog(plugin.resolve("skills/$skill")))
                .describedAs("the plugin folder that %s names in the plugin", skill)
                .isEqualTo(plugin)
        }
        assertThat(root.resolve("${InstallLayout.PLUGIN_DIR}/rules/tests.toml")).isRegularFile()
    }

    @Test
    fun `every path below the directory of a skill exists in the copy of a consumer and in the plugin`() {
        val root = consumer()

        val copies = DIRS.flatMap { dir -> skills.map { root.resolve("$dir/$it") } }
        (copies + skills.map { plugin.resolve("skills/$it") }).forEach { dir ->
            val paths = SPAN.findAll(text(dir)).map { it.groupValues[1] }.toList()
            assertThat(paths).describedAs("the paths in %s", dir).isNotEmpty()
            paths.forEach { path ->
                assertThat(dir.resolve(path).normalize()).describedAs("%s in %s", path, dir).exists()
            }
        }
    }

    @Test
    fun `install copies review-comments without review-tests, since it makes its own copy`() {
        val repository = Repository(work.resolve("consumer"))
        val config = InstallLayout.config("skills" to listOf("review-comments"))

        val alone = VendoredCopy(repository.root, config, Resources(plugin), "1").write()

        assertThat(alone.exitCode).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(text(plugin.resolve("skills/review-comments"))).doesNotContain("/review-tests/")
        assertThat(repository.root.resolve(".agents/skills/review-comments/SKILL.md")).exists()
    }

    @Test
    fun `the skills that name a file of another skill are those of the table that install checks`() {
        val reads =
            skills
                .associateWith { skill ->
                    SIBLING.findAll(text(plugin.resolve("skills/$skill"))).map { it.groupValues[1] }.toSet()
                }.filterValues { it.isNotEmpty() }

        assertThat(reads).isEqualTo(VendoredCopy.READS.mapValues { it.value.toSet() })
    }

    @Test
    fun `each skill runs the command line through the wrapper script, which it finds in the plugin and in each copy`() {
        val root = consumer()
        val users = skills.filter { SKILL_WRAPPER_SCRIPT.containsMatchIn(text(plugin.resolve("skills/$it"))) }

        assertThat(users).contains("review-repo", "review-diff", "review-rework", "review-tests", "review-comments")
        assertThat(skills).noneMatch { "java -jar" in text(plugin.resolve("skills/$it")) }
        val copies = DIRS.flatMap { dir -> users.map { root.resolve("$dir/$it") } }
        (
            users.map { plugin.resolve("skills/$it") to plugin.resolve("hooks/run-code-slop.sh") } +
                copies.map { it to root.resolve(InstallLayout.WRAPPER_SCRIPT) }
        ).forEach { [dir, wrapperScript] ->
            val named = SKILL_WRAPPER_SCRIPT.findAll(text(dir)).map { dir.resolve(it.groupValues[1]).normalize() }
            assertThat(named.toSet())
                .describedAs("the wrapper script of %s", dir)
                .containsExactly(wrapperScript)
        }
    }

    private companion object {
        val SKILL_WRAPPER_SCRIPT = Regex("""<skill-dir>/([^\s`"]*code-slop\.sh)""")
        val DIRS = listOf(".claude/skills", ".agents/skills", "tools/agent/skills")
        val CATALOG = Regex("""the plugin is in `<skill-dir>/([^`]*)`""")
        val SPAN = Regex("""`<skill-dir>/([^`]*)`""")
        val SIBLING = Regex("""<skill-dir>/\.\./([a-z0-9][a-z0-9-]*)""")
    }
}

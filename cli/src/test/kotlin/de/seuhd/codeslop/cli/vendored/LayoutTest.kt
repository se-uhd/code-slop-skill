package de.seuhd.codeslop.cli.vendored

import de.seuhd.codeslop.cli.catalog.Resources
import de.seuhd.codeslop.cli.config.Config
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.nio.file.Path

/**
 * The runner in the copies that `vendor` writes from the files of the plugin. Each copy of a skill and of the shell
 * sampler names the runner of its layout, and a layout that leaves out the runner is refused.
 */
class LayoutTest {
    private val plugin = Resources.repository(Path.of(System.getProperty("user.dir")).parent)

    private fun layout(
        vararg entries: Pair<String, Any>,
        review: Boolean = false
    ) = Layout(Config(mapOf(*entries)), plugin, "1", GIT_HOOKS.takeIf { review })

    private fun named(
        pattern: Regex,
        dir: String,
        text: String
    ): Set<Path> = pattern.findAll(text).map { Path.of(dir).resolve(it.groupValues[1]).normalize() }.toSet()

    @Test
    fun `each copy of a skill and of the shell sampler names the runner of its layout`() {
        val dirs = listOf(".claude/skills", ".agents/skills", "tools/agent/skills")
        val layouts =
            mapOf(
                layout("skills-dir" to dirs) to ".claude/hooks/code-slop.sh",
                layout("skills-dir" to dirs, "launcher" to "tools/hook.sh") to "tools/code-slop.sh",
                layout("skills-dir" to dirs, "launcher" to "", "pi-extension" to "", "runner" to "bin/code-slop.sh") to
                    "bin/code-slop.sh"
            )
        val skill = plugin.read("skills/review-tests/SKILL.md")
        val sampler = plugin.read(SAMPLER)

        layouts.forEach { (layout, runner) ->
            assertThat(layout.problems).isEmpty()
            dirs.forEach { dir ->
                val copy = layout.skillText(dir, "review-tests", "SKILL.md", skill)
                assertThat(named(SKILL_RUNNER, "$dir/review-tests", copy))
                    .describedAs("the runner of review-tests in %s", dir)
                    .containsExactly(Path.of(runner))
            }
            assertThat(named(SAMPLER_RUNNER, SAMPLER_COPY, layout.catalogText(SAMPLER, sampler)))
                .describedAs("the runner of the shell sampler")
                .containsExactly(Path.of(runner))
        }
        assertThat(named(SAMPLER_RUNNER, "mutation/shell-sampler", sampler))
            .containsExactly(Path.of(Layout.RUNNER_SCRIPT))
    }

    @Test
    fun `refuses a layout without the runner, also when none of its copies runs the runner`() {
        val none = arrayOf<Pair<String, Any>>("launcher" to "", "pi-extension" to "", "runner" to "")
        val noSkills = "skills" to emptyList<String>()
        val refused =
            listOf(
                layout("runner" to ""),
                layout(*none, noSkills, "catalog" to listOf("rules"), review = true),
                layout(*none, "skills" to listOf("domain-model"), "languages" to listOf("kotlin")),
                layout(*none, noSkills, "catalog" to listOf("rules", "mutation"), "languages" to listOf("go"))
            )

        assertThat(refused).allSatisfy { layout ->
            assertThat(layout.problems).singleElement().matches { "[vendor] runner" in it }
        }
        assertThat(layout(*none.dropLast(1).toTypedArray()).problems).isEmpty()
    }

    @Test
    fun `the scripts that only start the CLI are the runner and the shell sampler of the plugin and of the layout`() {
        val config = Config(mapOf("vendor" to mapOf("launcher" to "tools/hook.sh")))
        val sampler = plugin.read(SAMPLER)

        val scripts = VendoredTexts.cliScripts(config, plugin)
        val wrong = VendoredTexts.cliScripts(Config(mapOf("vendor" to "tools")), plugin)

        assertThat(scripts).contains(plugin.read(Layout.RUNNER_SCRIPT), sampler).hasSize(EXPECTED_SCRIPTS)
        assertThat((scripts - setOf(sampler)).flatMap { named(SAMPLER_RUNNER, SAMPLER_COPY, it) })
            .containsExactly(Path.of("tools/code-slop.sh"))
        assertThat(wrong).containsExactlyInAnyOrder(plugin.read(Layout.RUNNER_SCRIPT), sampler)
    }

    private companion object {
        const val GIT_HOOKS = ".githooks"
        const val SAMPLER = "mutation/shell-sampler/mutation-run.sh"
        const val SAMPLER_COPY = "${Layout.CATALOG}/mutation/shell-sampler"
        const val EXPECTED_SCRIPTS = 3
        val SKILL_RUNNER = Regex("""<skill-dir>/([^\s`"]*code-slop\.sh)""")
        val SAMPLER_RUNNER = Regex("""\$\(dirname "\$0"\)/([^\s`"]*\.sh)""")
    }
}

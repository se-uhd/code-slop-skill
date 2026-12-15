package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.json.Json
import de.seuhd.codeslop.cli.support.Repository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource
import java.nio.file.Path

/**
 * The shell tools of [ShellGuard.SHELLS], which the launcher, the hook template of Claude Code, the dispatcher, and
 * the guard have to name alike.
 */
class ShellToolsTest {
    @TempDir
    lateinit var work: Path

    @Test
    fun `names exactly the shell tools of the guard in each pattern of the launcher that names more than one`() {
        val patterns =
            ALTERNATION
                .findAll(PluginHooks.launcher())
                .map { match -> match.value.lowercase().split('|') }
                .filter { names -> names.count { it in ShellGuard.SHELLS } > 1 }
                .toList()

        assertThat(patterns).isNotEmpty().allSatisfy {
            assertThat(it).containsExactlyInAnyOrderElementsOf(ShellGuard.SHELLS)
        }
    }

    @Test
    fun `names exactly the shell tools beside edit tools in each matcher of the template that names a shell tool`() {
        val shells =
            PluginHooks.matchers().mapValues { (_, matchers) ->
                matchers.filter { names -> names.any { it.lowercase() in ShellGuard.SHELLS } }
            }

        assertThat(shells.filterValues { it.isNotEmpty() }.keys)
            .containsExactlyInAnyOrder("PreToolUse", "PostToolUse", "PostToolUseFailure")
        assertThat(shells.values.flatten()).allSatisfy { names ->
            assertThat(names.map { it.lowercase() } - ShellGuard.EDITS)
                .containsExactlyInAnyOrderElementsOf(ShellGuard.SHELLS)
        }
    }

    @ParameterizedTest
    @MethodSource("shells")
    fun `refuses a push that skips the hook and checks a new commit through each shell tool`(tool: String) {
        val repository = Repository(work.resolve("repo"))
        repository.write("code-slop.toml", "[review]\nrequired = true\n")
        repository.write(SLEEPY_TEST, SLEEPY)
        repository.commit()
        val event = { name: String, command: String ->
            val text = Events.text("claude", name, repository.root, command = command)
            checkNotNull(HookEvent.parse(text.replace("\"Bash\"", "\"$tool\""), work))
        }

        val push = Dispatcher(repository.root).handle(event("pre-tool-use-bash", "git push --no-verify origin main"))
        val commit = Dispatcher(repository.root).handle(event("post-tool-use-bash", "git commit -m x"))
        val answer = (Json.parse(push.stdout) as Map<*, *>)["hookSpecificOutput"] as Map<*, *>

        assertThat(answer["permissionDecision"]).isEqualTo("deny")
        assertThat(commit.exitCode).isEqualTo(CheckResult.EXIT_VIOLATIONS)
        assertThat(commit.stderr).contains("[fixed-sleep]")
    }

    private companion object {
        val ALTERNATION = Regex("""[A-Za-z_]+(?:\|[A-Za-z_]+)+""")
        const val SLEEPY_TEST = "src/test/kotlin/SleepyTest.kt"
        const val SLEEPY =
            "import org.junit.jupiter.api.Test\n\nclass SleepyTest {\n    @Test\n    fun x() {\n" +
                "        Thread.sleep(10)\n    }\n}\n"

        @JvmStatic
        fun shells(): List<String> = PluginHooks.shells()
    }
}

package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.json.Json
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Path

/** The hook files of Claude Code and Codex, in the plugin and in the copies that this repository uses. */
class ClientHooksTest {
    private val repository: Path = Path.of(System.getProperty("user.dir")).parent

    /** The matchers of each event of the hook file [path], with an empty matcher for a group without one. */
    private fun matchers(path: String): Map<String, List<String>> {
        val hooks = (Json.parse(repository.resolve(path).toFile().readText()) as Map<*, *>)["hooks"] as Map<*, *>
        return hooks.entries.associate { (event, groups) ->
            event.toString() to (groups as List<*>).map { ((it as Map<*, *>)["matcher"] ?: "").toString() }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = ["plugins/code-slop/hooks/claude-settings.json", ".claude/settings.json"])
    fun `lets Claude Code run the hook at the start of a turn and after a failed shell command`(path: String) {
        val matchers = matchers(path)

        assertThat(matchers.keys).contains("UserPromptSubmit", "PostToolUse", "PostToolUseFailure", "Stop")
        assertThat(matchers.getValue("PostToolUseFailure")).anyMatch { Regex(it).matches("Bash") }
    }

    @ParameterizedTest
    @ValueSource(strings = ["plugins/code-slop/hooks/codex-hooks.json", ".codex/hooks.json"])
    fun `lets Codex run the hook at the start of a turn`(path: String) {
        assertThat(matchers(path).keys).contains("UserPromptSubmit", "PostToolUse", "Stop")
    }
}

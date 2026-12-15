package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.json.Json
import java.nio.file.Files
import java.nio.file.Path

/** The hook template `claude-settings.json` and the launcher of the plugin in the checkout that runs the tests. */
object PluginHooks {
    private val hooks: Path = Path.of(System.getProperty("user.dir")).parent.resolve("plugins/code-slop/hooks")

    /** The text of the launcher `code-slop-hook.sh`. */
    fun launcher(): String = Files.readString(hooks.resolve("code-slop-hook.sh"))

    /** The tool names of each matcher in the template, by event. */
    fun matchers(): Map<String, List<List<String>>> {
        val settings = Json.parse(Files.readString(hooks.resolve("claude-settings.json"))) as Map<*, *>
        return (settings["hooks"] as Map<*, *>).entries.associate { (event, groups) ->
            event.toString() to
                (groups as List<*>).mapNotNull { (it as Map<*, *>)["matcher"] as? String }.map { it.split('|') }
        }
    }

    /** The names that the template gives the shell tools of [ShellGuard.SHELLS]. */
    fun shells(): List<String> =
        matchers()
            .values
            .flatten()
            .flatten()
            .filter { it.lowercase() in ShellGuard.SHELLS }
            .distinct()
}

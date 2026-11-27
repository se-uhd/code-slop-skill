package de.seuhd.codeslop.cli.vendor

import de.seuhd.codeslop.cli.catalog.Resources
import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.json.Json
import java.nio.file.Files
import java.nio.file.Path

/**
 * Compares the hook registrations of Claude Code (`.claude/settings.json`) and Codex (`.codex/hooks.json`) with the
 * events that the launcher needs, as the templates of the plugin register them. `vendor` does not rewrite these files,
 * so `vendor --check` names each missing registration with the snippet to add, and each event that the launcher does
 * not handle. A registration before a tool call is needed only when `[hook] posts` of [config] is true, and one that
 * runs the launcher with `--session` only when `[session]` switches a part on. The pi extension registers its events
 * itself and is a copy that `vendor --check` compares as a whole.
 */
internal class Registrations(
    private val root: Path,
    private val plugin: Resources,
    private val launcher: String,
    /** The agents whose registrations a repository keeps: `claude`, `codex`, or both. */
    private val agents: List<String>,
    private val config: Config = Config.EMPTY
) {
    fun violations(): List<Violation> =
        FILES.filterKeys { it in agents }.values.flatMap { (path, template) ->
            compare(path, runCatching { Json.parse(plugin.read("hooks/$template")) }.getOrNull() as? Map<*, *>)
        }

    private fun compare(
        path: String,
        template: Map<*, *>?
    ): List<Violation> {
        val needed = entries(template).filter { (event, entry) -> needs(event, entry) }
        val file = root.resolve(path)
        val actual =
            if (Files.isRegularFile(
                    file
                )
            ) {
                entries(runCatching { Json.parse(Files.readString(file)) }.getOrNull())
            } else {
                null
            }
        val launcherName = launcher.substringAfterLast('/')
        val ours = actual.orEmpty().filter { (_, entry) -> commands(entry).any { launcherName in it } }
        val missing =
            needed.filter { (event, entry) ->
                ours.none { (e, it) ->
                    e == event && covers(matcher(it), matcher(entry)) && session(entry) in modes(it)
                }
            }
        val known = entries(template).map { it.first }.toSet()
        val extra = ours.map { it.first }.distinct().filter { it !in known }
        return missing.map { (event, entry) ->
            Violation(
                path,
                null,
                "registers no $event hook that runs $launcher. Add to hooks.$event: ${Json.write(entry)}"
            )
        } + extra.map { event -> Violation(path, null, "registers $launcher for $event, which it does not handle.") }
    }

    /** Whether the repository needs the [entry] of the template for [event] with the parts that it switches on. */
    private fun needs(
        event: String,
        entry: Map<*, *>
    ): Boolean =
        when {
            session(entry) -> SESSION_PARTS.any { config.bool("session.$it") == true }
            event == "PreToolUse" -> config.bool("hook.posts") == true
            else -> true
        }

    /** Whether the commands of [entry] run the launcher with `--session`. */
    private fun session(entry: Map<*, *>): Boolean = commands(entry).any { it.endsWith(SESSION_FLAG) }

    /** Whether the commands of [entry] run the launcher with `--session`, without it, or both. */
    private fun modes(entry: Map<*, *>): Set<Boolean> = commands(entry).map { it.endsWith(SESSION_FLAG) }.toSet()

    /** The pairs of event and entry of the `hooks` table of a settings file. */
    private fun entries(settings: Any?): List<Pair<String, Map<*, *>>> =
        ((settings as? Map<*, *>)?.get("hooks") as? Map<*, *>).orEmpty().flatMap { (event, list) ->
            (list as? List<*>).orEmpty().filterIsInstance<Map<*, *>>().map { event.toString() to it }
        }

    private fun commands(entry: Map<*, *>): List<String> =
        (entry["hooks"] as? List<*>).orEmpty().filterIsInstance<Map<*, *>>().mapNotNull { it["command"]?.toString() }

    /** The tools of the matcher of an entry, or null for an entry without a matcher, which matches every tool. */
    private fun matcher(entry: Map<*, *>): Set<String>? =
        (entry["matcher"] as? String)
            ?.split('|')
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?.toSet()

    private fun covers(
        actual: Set<String>?,
        needed: Set<String>?
    ): Boolean = actual == null || (needed != null && actual.containsAll(needed))

    private companion object {
        private const val SESSION_FLAG = "--session"
        private val SESSION_PARTS = listOf("briefs", "reports", "replies")
        private val FILES =
            mapOf(
                "claude" to (".claude/settings.json" to "claude-settings.json"),
                "codex" to (".codex/hooks.json" to "codex-hooks.json")
            )
    }
}

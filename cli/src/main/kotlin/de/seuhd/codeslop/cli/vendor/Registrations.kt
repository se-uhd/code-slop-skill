package de.seuhd.codeslop.cli.vendor

import de.seuhd.codeslop.cli.catalog.Resources
import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.json.Json
import java.nio.file.Files
import java.nio.file.Path

/**
 * Compares the hook registrations of Claude Code (`.claude/settings.json`) and Codex (`.codex/hooks.json`) with the
 * events that the launcher needs, as the templates of the plugin register them. `vendor` does not rewrite these files,
 * so `vendor --check` names each missing registration with the snippet to add, and each event that the launcher does
 * not handle. The pi extension registers its events itself and is a copy that `vendor --check` compares as a whole.
 */
internal class Registrations(
    private val root: Path,
    private val plugin: Resources,
    private val launcher: String,
    /** The agents whose registrations a repository keeps: `claude`, `codex`, or both. */
    private val agents: List<String>
) {
    fun violations(): List<Violation> =
        FILES.filterKeys { it in agents }.values.flatMap { (path, template) ->
            compare(path, runCatching { Json.parse(plugin.read("hooks/$template")) }.getOrNull() as? Map<*, *>)
        }

    private fun compare(
        path: String,
        template: Map<*, *>?
    ): List<Violation> {
        val needed = entries(template)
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
                ours.none { (e, it) -> e == event && covers(matcher(it), matcher(entry)) }
            }
        val extra = ours.map { it.first }.distinct().filter { event -> needed.none { it.first == event } }
        return missing.map { (event, entry) ->
            Violation(
                path,
                null,
                "registers no $event hook that runs $launcher. Add to hooks.$event: ${Json.write(entry)}"
            )
        } + extra.map { event -> Violation(path, null, "registers $launcher for $event, which it does not handle.") }
    }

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
        private val FILES =
            mapOf(
                "claude" to (".claude/settings.json" to "claude-settings.json"),
                "codex" to (".codex/hooks.json" to "codex-hooks.json")
            )
    }
}

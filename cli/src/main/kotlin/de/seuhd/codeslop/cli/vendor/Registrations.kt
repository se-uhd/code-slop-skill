package de.seuhd.codeslop.cli.vendor

import de.seuhd.codeslop.cli.catalog.Resources
import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.hook.PostTool
import de.seuhd.codeslop.cli.json.Json
import java.nio.file.Files
import java.nio.file.Path

internal class Registrations(
    private val root: Path,
    private val plugin: Resources,
    private val launcher: String,
    private val agents: List<String>,
    private val config: Config = Config.EMPTY
) {
    private val required = config.bool("review.required") == true

    fun violations(): List<Violation> =
        FILES.filterKeys { it in agents }.values.flatMap { (path, template) ->
            val text = plugin.read("hooks/$template").replace(Layout.DEFAULT_LAUNCHER, launcher)
            val parsed = runCatching { Json.parse(text) }.getOrNull() as? Map<*, *>
            val ours = ours(path)
            compare(path, parsed, ours) + postTools(path, parsed, ours)
        }

    private fun ours(path: String): List<Pair<String, Map<*, *>>> {
        val file = root.resolve(path)
        val actual =
            if (Files.isRegularFile(
                    file
                )
            ) {
                runCatching { Json.parse(Files.readString(file)) }.getOrNull()
            } else {
                null
            }
        return entries(actual).filter { (_, entry) -> commands(entry).any { launcher in it } }
    }

    private fun compare(
        path: String,
        template: Map<*, *>?,
        ours: List<Pair<String, Map<*, *>>>
    ): List<Violation> {
        val needed = entries(template).filter { (event, entry) -> needs(event, entry) }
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

    private fun postTools(
        path: String,
        template: Map<*, *>?,
        ours: List<Pair<String, Map<*, *>>>
    ): List<Violation> {
        val tools = if (config.bool("hook.posts") == true) PostTool.of(config).map { it.name.pattern } else emptyList()
        val handler = entries(template).firstOrNull { (event, entry) -> event == "PreToolUse" && !session(entry) }
        val registered = ours.filter { (event, entry) -> event == "PreToolUse" && !session(entry) }
        return tools
            .filter { tool ->
                registered.none { (_, entry) -> reaches(entry["matcher"] as? String, tool) }
            }.map {
                val snippet = handler?.second.orEmpty() + ("matcher" to it)
                Violation(
                    path,
                    null,
                    "registers $launcher before no call of the tool $it of [[hook.post-tools]]. Add to " +
                        "hooks.PreToolUse: ${Json.write(snippet)}"
                )
            }
    }

    private fun needs(
        event: String,
        entry: Map<*, *>
    ): Boolean =
        when {
            session(entry) -> {
                SESSION_PARTS.any { config.bool("session.$it") == true }
            }

            // ADR-016 the start and the end of a subagent, which the witness of a review record needs
            event == "SubagentStop" || matcher(entry).orEmpty().any { it in WITNESS_TOOLS } -> {
                required
            }

            // ADR-016 the guard of a push and of the review records before a shell command and an edit tool
            event == "PreToolUse" && matcher(entry).orEmpty().any { it in EDIT_TOOLS } -> {
                required
            }

            event == "PreToolUse" -> {
                config.bool("hook.posts") == true || required
            }

            else -> {
                true
            }
        }

    private fun session(entry: Map<*, *>): Boolean = commands(entry).any { it.endsWith(SESSION_FLAG) }

    private fun modes(entry: Map<*, *>): Set<Boolean> = commands(entry).map { it.endsWith(SESSION_FLAG) }.toSet()

    private fun entries(settings: Any?): List<Pair<String, Map<*, *>>> =
        ((settings as? Map<*, *>)?.get("hooks") as? Map<*, *>).orEmpty().flatMap { (event, list) ->
            (list as? List<*>).orEmpty().filterIsInstance<Map<*, *>>().map { event.toString() to it }
        }

    private fun commands(entry: Map<*, *>): List<String> =
        (entry["hooks"] as? List<*>).orEmpty().filterIsInstance<Map<*, *>>().mapNotNull { it["command"]?.toString() }

    private fun matcher(entry: Map<*, *>): Set<String>? =
        (entry["matcher"] as? String)
            ?.takeUnless { it.isBlank() || it.trim() == "*" }
            ?.split('|')
            ?.map { it.trim() }
            ?.toSet()

    private fun covers(
        actual: Set<String>?,
        needed: Set<String>?
    ): Boolean = actual == null || (needed != null && actual.containsAll(needed))

    private companion object {
        private const val SESSION_FLAG = "--session"
        private val SESSION_PARTS = listOf("briefs", "reports", "replies")
        private val WITNESS_TOOLS = setOf("Agent", "SendMessage", "SubagentHandback")
        private val EDIT_TOOLS = setOf("Edit", "Write", "MultiEdit", "apply_patch")
        private val FILES =
            mapOf(
                "claude" to (".claude/settings.json" to "claude-settings.json"),
                "codex" to (".codex/hooks.json" to "codex-hooks.json")
            )
    }
}

private fun reaches(
    matcher: String?,
    tool: String
): Boolean =
    when {
        matcher.isNullOrEmpty() || matcher == "*" || matcher == tool -> {
            true
        }

        PATTERN.containsMatchIn(tool) -> {
            false
        }

        else -> {
            tool in matcher.split('|').map(String::trim) ||
                runCatching { Regex(matcher).matches(tool) }.getOrDefault(false)
        }
    }

private val PATTERN = Regex("""[\\^$.|?*+()\[\]{}]""")

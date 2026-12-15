package de.seuhd.codeslop.cli.vendor

import de.seuhd.codeslop.cli.catalog.Resources
import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.hook.PostTool
import de.seuhd.codeslop.cli.hook.Session
import de.seuhd.codeslop.cli.hook.ShellGuard
import de.seuhd.codeslop.cli.json.Json
import de.seuhd.codeslop.cli.review.ReviewConfig
import de.seuhd.codeslop.cli.vendored.Layout
import java.nio.file.Files
import java.nio.file.Path

internal class Registrations(
    private val root: Path,
    private val plugin: Resources,
    private val launcher: String,
    private val agents: List<String>,
    private val config: Config = Config.EMPTY
) {
    private val required = config.bool(ReviewConfig.REQUIRED) == true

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

    // ADR-016 each group of the template that the configuration needs must be registered with the command of the
    // template. Every command that runs the launcher must be one that the template uses for its event and mode. Only
    // those commands exit 0, or ask before a call that the push guard checks, where the checked-out branch lacks the
    // launcher, as a branch from before code-slop does
    private fun compare(
        path: String,
        template: Map<*, *>?,
        ours: List<Pair<String, Map<*, *>>>
    ): List<Violation> {
        val groups = entries(template)
        val missing =
            groups.filter { (event, entry) ->
                needs(event, entry) &&
                    ours.none { (e, it) ->
                        e == event && covers(matcher(it), matcher(entry)) && commands(it).containsAll(commands(entry))
                    }
            }
        val known = groups.map { it.first }.toSet()
        val extra = ours.map { it.first }.distinct().filter { it !in known }
        return buildList {
            missing.mapTo(this) { (event, entry) ->
                Violation(
                    path,
                    null,
                    "registers no $event hook that runs $launcher. Add to hooks.$event: ${Json.write(entry)}"
                )
            }
            ours.flatMapTo(this) { (event, entry) -> others(path, groups, event, entry) }
            extra.mapTo(this) { event ->
                Violation(path, null, "registers $launcher for $event, which it does not handle.")
            }
        }
    }

    // ADR-016 a violation for each command of the group [entry] at [event] that runs the launcher, where none of the
    // [groups] of the template for the same event and mode uses that command. It names the group of the template that
    // shares a tool with [entry]
    private fun others(
        path: String,
        groups: List<Pair<String, Map<*, *>>>,
        event: String,
        entry: Map<*, *>
    ): List<Violation> =
        commands(entry).filter { launcher in it }.mapNotNull { command ->
            val same = groups.filter { (e, it) -> e == event && session(it) == command.endsWith(SESSION_FLAG) }
            val tools = matcher(entry)
            val group =
                same.firstOrNull { (_, it) -> tools == null || matcher(it)?.any(tools::contains) != false }
                    ?: same.firstOrNull()
            group?.takeIf { same.none { (_, it) -> command in commands(it) } }?.let { (_, used) ->
                val calls = entry["matcher"]?.let { " for calls of $it" }.orEmpty()
                Violation(
                    path,
                    null,
                    "runs $launcher at $event$calls with a command that the template does not use there. Use in " +
                        "hooks.$event: ${Json.write(used)}"
                )
            }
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
                    "does not run $launcher before calls of $it, a tool in [[hook.post-tools]]. Add to " +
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
                Session.SESSION_CHECKS.any { config.bool("session.$it") == true }
            }

            // ADR-016 the start and the end of a subagent, which the witness of a review record needs
            event == "SubagentStop" || matcher(entry).orEmpty().any { it in WITNESS_TOOLS } -> {
                required
            }

            // ADR-016 the guards of pushes and review records, which run before a shell command or an edit tool. The
            // edit tools are those of the guard, which names them in lowercase
            event == "PreToolUse" && matcher(entry).orEmpty().any { it.lowercase() in ShellGuard.EDITS } -> {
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
        private val WITNESS_TOOLS = setOf("Agent", "SendMessage", "SubagentHandback")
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

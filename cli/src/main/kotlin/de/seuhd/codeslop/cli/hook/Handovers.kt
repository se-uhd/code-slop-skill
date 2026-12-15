package de.seuhd.codeslop.cli.hook

/**
 * Reads the brief to a subagent and the report of a subagent from the tool calls of the recorded events: `Agent`,
 * `SendMessage`, and `SubagentHandback` in Claude Code, and `Agent`, `steer_subagent`, and `subagent` in pi. Codex
 * encrypts the brief of `spawn_agent` and sends the report with `SubagentStop` (docs/design.md).
 */
object Handovers {
    /** The brief in the tool input of [event], or null when the tool does not send a brief to a subagent. */
    fun brief(event: HookEvent): String? =
        when (event.tool) {
            "agent" -> event.input["prompt"] as? String
            "sendmessage" -> (event.input["message"] ?: event.input["content"]) as? String
            "steer_subagent" -> event.input["message"] as? String
            "subagent" -> subagentTasks(event.input)
            else -> null
        }?.takeIf { it.isNotBlank() }

    /** The report in the tool input of [event], or null when the tool does not return a report. */
    fun report(event: HookEvent): String? =
        if (event.tool == "subagenthandback") (event.input["message"] as? String)?.takeIf { it.isNotBlank() } else null

    private fun subagentTasks(input: Map<*, *>): String? {
        val items = (input["tasks"] as? List<*>).orEmpty() + (input["chain"] as? List<*>).orEmpty()
        val tasks =
            listOfNotNull(input["task"] as? String) + items.mapNotNull { (it as? Map<*, *>)?.get("task") as? String }
        return tasks.takeIf { it.isNotEmpty() }?.joinToString("\n\n")
    }
}

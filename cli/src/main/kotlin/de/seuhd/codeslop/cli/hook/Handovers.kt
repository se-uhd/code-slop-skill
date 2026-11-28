package de.seuhd.codeslop.cli.hook

/**
 * The brief of a subagent and the report that a subagent returns, in the tools and fields of the recorded events:
 * `Agent`, `SendMessage`, and `SubagentHandback` of Claude Code, and `Agent`, `steer_subagent`, and `subagent` of pi.
 * Codex sends the brief of `spawn_agent` encrypted, and its report arrives with `SubagentStop` (docs/design.md).
 */
object Handovers {
    /** The brief in the input of a call of [event], or null when the tool hands no brief to a subagent. */
    fun brief(event: HookEvent): String? =
        when (event.tool) {
            "agent" -> event.input["prompt"] as? String
            "sendmessage" -> (event.input["message"] ?: event.input["content"]) as? String
            "steer_subagent" -> event.input["message"] as? String
            "subagent" -> subagentTasks(event.input)
            else -> null
        }?.takeIf { it.isNotBlank() }

    /** The report in the input of a call of [event], or null when the tool returns no report. */
    fun report(event: HookEvent): String? =
        if (event.tool == "subagenthandback") (event.input["message"] as? String)?.takeIf { it.isNotBlank() } else null

    private fun subagentTasks(input: Map<*, *>): String? {
        val items = (input["tasks"] as? List<*>).orEmpty() + (input["chain"] as? List<*>).orEmpty()
        val tasks =
            listOfNotNull(input["task"] as? String) + items.mapNotNull { (it as? Map<*, *>)?.get("task") as? String }
        return tasks.takeIf { it.isNotEmpty() }?.joinToString("\n\n")
    }
}

package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.json.Json

/** What the hook prints and the exit code that the client reads. */
data class HookOutput(
    val exitCode: Int,
    val stdout: String = "",
    val stderr: String = ""
) {
    companion object {
        /**
         * The output after a tool call: violations on stderr with exit code 2, and failures on stderr with 1. Otherwise
         * the exit code is 0, and stdout holds the notes as `additionalContext` of [eventName] and [user] as
         * `systemMessage`.
         */
        fun of(
            result: CheckResult,
            eventName: String = "PostToolUse",
            user: List<String> = emptyList()
        ): HookOutput =
            when (result.exitCode) {
                CheckResult.EXIT_VIOLATIONS -> {
                    HookOutput(
                        CheckResult.EXIT_VIOLATIONS,
                        stderr =
                            buildList {
                                addAll(result.violations.map { it.toString() })
                                addAll(result.failures)
                                addAll(result.notes)
                            }.joinToString(
                                "\n"
                            )
                    )
                }

                CheckResult.EXIT_FAILURE -> {
                    HookOutput(CheckResult.EXIT_FAILURE, stderr = result.failures.joinToString("\n"))
                }

                else -> {
                    val context =
                        result.notes.takeIf { it.isNotEmpty() }?.let {
                            mapOf(
                                "hookSpecificOutput" to
                                    mapOf("hookEventName" to eventName, "additionalContext" to it.joinToString("\n"))
                            )
                        }
                    val message =
                        user.takeIf { it.isNotEmpty() }?.let {
                            mapOf(
                                "systemMessage" to it.joinToString("\n")
                            )
                        }
                    val json = context.orEmpty() + message.orEmpty()
                    HookOutput(CheckResult.EXIT_CLEAN, stdout = if (json.isEmpty()) "" else Json.write(json))
                }
            }

        /**
         * The output before a tool call: a `permissionDecision` in `hookSpecificOutput` with its reason for a refusal
         * or a question to the user, `additionalContext` for a note, and `systemMessage` for the user. Claude Code,
         * Codex, and the pi extension read the same form.
         */
        fun beforeTool(decision: TextGuard.Decision): HookOutput {
            val output =
                when (decision) {
                    is TextGuard.Decision.Deny -> {
                        mapOf(
                            "permissionDecision" to "deny",
                            "permissionDecisionReason" to decision.reason
                        )
                    }

                    is TextGuard.Decision.Ask -> {
                        mapOf(
                            "permissionDecision" to "ask",
                            "permissionDecisionReason" to decision.reason
                        )
                    }

                    is TextGuard.Decision.Allow -> {
                        decision.note?.let { mapOf("additionalContext" to it) }
                    }
                }
            val user = (decision as? TextGuard.Decision.Allow)?.user?.let { mapOf("systemMessage" to it) }
            if (output == null && user == null) return HookOutput(CheckResult.EXIT_CLEAN)
            val specific = mapOf("hookSpecificOutput" to mapOf("hookEventName" to "PreToolUse") + output.orEmpty())
            return HookOutput(CheckResult.EXIT_CLEAN, stdout = Json.write(specific + user.orEmpty()))
        }

        /** The output that adds [context] for the agent at [eventName], or empty output when [context] is empty. */
        fun context(
            context: String?,
            eventName: String
        ): HookOutput =
            if (context.isNullOrEmpty()) {
                HookOutput(CheckResult.EXIT_CLEAN)
            } else {
                HookOutput(
                    CheckResult.EXIT_CLEAN,
                    stdout =
                        Json.write(
                            mapOf(
                                "hookSpecificOutput" to
                                    mapOf("hookEventName" to eventName, "additionalContext" to context)
                            )
                        )
                )
            }
    }
}

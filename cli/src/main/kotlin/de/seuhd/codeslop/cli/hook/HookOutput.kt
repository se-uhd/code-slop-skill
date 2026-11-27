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
         * The output after a tool call: the violations on stderr with exit code 2, the failures with 1, and the notes
         * as `additionalContext` of the event [eventName] on stdout with 0.
         */
        fun of(
            result: CheckResult,
            eventName: String = "PostToolUse"
        ): HookOutput =
            when (result.exitCode) {
                CheckResult.EXIT_VIOLATIONS -> {
                    HookOutput(
                        CheckResult.EXIT_VIOLATIONS,
                        stderr =
                            (result.violations.map { it.toString() } + result.failures + result.notes).joinToString(
                                "\n"
                            )
                    )
                }

                CheckResult.EXIT_FAILURE -> {
                    HookOutput(CheckResult.EXIT_FAILURE, stderr = result.failures.joinToString("\n"))
                }

                else -> {
                    HookOutput(
                        CheckResult.EXIT_CLEAN,
                        stdout =
                            if (result.notes.isEmpty()) {
                                ""
                            } else {
                                Json.write(
                                    mapOf(
                                        "hookSpecificOutput" to
                                            mapOf(
                                                "hookEventName" to eventName,
                                                "additionalContext" to result.notes.joinToString("\n")
                                            )
                                    )
                                )
                            }
                    )
                }
            }

        /**
         * The output before a tool call: `permissionDecision` of `hookSpecificOutput` with its reason for a refusal or
         * a question to the user, and `additionalContext` for a note, which Claude Code, Codex, and the pi extension
         * read in the same form.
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
                } ?: return HookOutput(CheckResult.EXIT_CLEAN)
            val json = Json.write(mapOf("hookSpecificOutput" to mapOf("hookEventName" to "PreToolUse") + output))
            return HookOutput(CheckResult.EXIT_CLEAN, stdout = json)
        }

        /** The output that adds [context] for the agent at the event [eventName], or no output without it. */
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

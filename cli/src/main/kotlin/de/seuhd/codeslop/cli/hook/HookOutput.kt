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
    }
}

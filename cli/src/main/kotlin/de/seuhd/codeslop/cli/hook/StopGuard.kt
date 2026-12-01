package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.config.Config
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest

/**
 * Decides whether the Stop hook blocks the end of a turn, and keeps it from blocking forever. It blocks while the
 * files that the session edited have findings, with three limits. A Stop event without `stop_hook_active` starts a new
 * count, and a repeated block needs findings that differ from the previous block. At most [maxBlocks] blocks follow a
 * prompt of the user, none with a limit of 0 or less. ADR 003 gives the protocol, and `StopHook.tla` checks it. The
 * messages name the [subject] of the findings and the [advice] on how to fix them, by default with the exemption
 * comment in the form [exemption] that the repository requires.
 */
class StopGuard(
    private val stateFile: Path,
    private val maxBlocks: Int,
    private val exemption: String = "code-slop: allow <key> <reason>",
    private val subject: String = "the files that the turn edited or in the baseline",
    private val advice: String =
        "Fix each one as its message says. For a justified case of a rule that accepts an exemption, add the comment " +
            "`$exemption` on the line or above it, in Markdown `<!-- $exemption -->`"
) {
    sealed interface Decision {
        /** Block the end of the turn and give [reason] to the agent. */
        data class Block(
            val reason: String
        ) : Decision

        /** End the turn, and show [message] to the user when findings remain. */
        data class Allow(
            val message: String?
        ) : Decision
    }

    fun decide(
        findings: List<String>,
        stopHookActive: Boolean
    ): Decision {
        // ADR-003 the count goes on while stop_hook_active is set, also in a run that goes on after an allowed end
        val state = if (stopHookActive) read() else null
        val count = state?.blocks ?: 0
        val fingerprint = fingerprint(findings)
        val allowed = findings.isEmpty() || count >= maxBlocks || state?.fingerprint == fingerprint
        if (allowed && state == null) Files.deleteIfExists(stateFile)
        return when {
            findings.isEmpty() -> {
                Decision.Allow(null)
            }

            allowed -> {
                Decision.Allow(
                    "code-slop: the turn ended with findings in $subject (${findings.size}):\n" +
                        findings.joinToString("\n")
                )
            }

            else -> {
                write(State(count + 1, fingerprint))
                Decision.Block(
                    "code-slop: findings in $subject (${findings.size}). $advice:\n" +
                        findings.joinToString("\n")
                )
            }
        }
    }

    private data class State(
        val blocks: Int,
        val fingerprint: String
    )

    private fun read(): State? {
        val values =
            if (Files.isRegularFile(stateFile)) {
                Files.readAllLines(stateFile).associate { it.substringBefore('=') to it.substringAfter('=') }
            } else {
                emptyMap()
            }
        return values["blocks"]?.toIntOrNull()?.let { State(it, values["fingerprint"].orEmpty()) }
    }

    private fun write(state: State) {
        Files.createDirectories(stateFile.parent)
        Files.writeString(stateFile, "blocks=${state.blocks}\nfingerprint=${state.fingerprint}\n")
    }

    private fun fingerprint(findings: List<String>): String =
        MessageDigest
            .getInstance("SHA-256")
            .digest(findings.sorted().joinToString("\n").toByteArray())
            .joinToString("") { "%02x".format(it) }

    companion object {
        const val DEFAULT_MAX_BLOCKS = 3

        /** The limit of `[hook] stop-blocks`, which the Stop hook and the hooks of the texts share (ADR 003). */
        fun maxBlocks(config: Config): Int = config.int("hook.stop-blocks") ?: DEFAULT_MAX_BLOCKS

        /** The state file of the session [sessionId] in the common Git directory [commonDir] of a repository. */
        fun stateFile(
            commonDir: Path,
            sessionId: String?
        ): Path = Session.stateDir(commonDir).resolve("${Session.STOP_PREFIX}${Session.name(sessionId)}")
    }
}

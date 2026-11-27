package de.seuhd.codeslop.cli.hook

import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest

/**
 * Decides whether the Stop hook blocks the end of a turn, and keeps it from blocking forever. It blocks while the
 * changed tests have findings, with three limits: a new turn starts a new count, a repeated block needs findings that
 * differ from the previous block, and at most [maxBlocks] blocks follow each other. `docs/adr/003-stop-hook.md` gives
 * the protocol, and `models/stop-hook/StopHook.tla` checks it.
 */
class StopGuard(
    private val stateFile: Path,
    private val maxBlocks: Int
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
        if (findings.isEmpty()) {
            Files.deleteIfExists(stateFile)
            return Decision.Allow(null)
        }
        val fingerprint = fingerprint(findings)
        val state = if (stopHookActive) read() else null
        val repeated = state != null && (state.blocks >= maxBlocks || state.fingerprint == fingerprint)
        return if (repeated) {
            Files.deleteIfExists(stateFile)
            Decision.Allow(
                "code-slop: the turn ended with findings in the changed tests (${findings.size}):\n" +
                    findings.joinToString("\n")
            )
        } else {
            write(State((state?.blocks ?: 0) + 1, fingerprint))
            Decision.Block(
                "code-slop found problems in the changed tests (${findings.size}). Fix each one, or justify it " +
                    "with a comment `code-slop: allow <ID> <reason>` on the line or above it:\n" +
                    findings.joinToString("\n")
            )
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

        /** The state file of the session [sessionId] in the Git directory [gitDir] of a worktree. */
        fun stateFile(
            gitDir: Path,
            sessionId: String?
        ): Path {
            val session = sessionId?.replace(Regex("[^A-Za-z0-9_-]"), "_")?.take(MAX_SESSION_LENGTH) ?: "default"
            return gitDir.resolve("code-slop/stop-$session")
        }

        private const val MAX_SESSION_LENGTH = 80
    }
}

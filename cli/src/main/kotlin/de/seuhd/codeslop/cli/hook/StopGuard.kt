package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.config.Config
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest

/**
 * Decides whether the Stop hook blocks the end of a turn because the files that the session edited have findings. A
 * Stop event without `stop_hook_active` restarts the count, and a repeated block needs findings that differ from the
 * previous block. At most [maxBlocks] blocks follow a user prompt, and none when the limit is 0 or less. ADR 003 gives
 * the protocol, and `StopHook.tla` checks it. With a [question], the guard asks about the passages that no block quoted
 * since the prompt, and after its first block it skips the `skipped` passages of [decide], such as those with a reason.
 */
class StopGuard(
    private val stateFile: Path,
    private val maxBlocks: Int,
    private val exemption: String = "code-slop: allow <key> <reason>",
    private val subject: String = "the files that the turn edited or in the baseline",
    private val advice: String =
        "Fix each finding as described in its message. Where a rule accepts an exemption and the case is justified, " +
            "add the comment `$exemption` on the line or the line above, or `<!-- $exemption -->` in Markdown",
    private val question: Question? = null
) {
    /**
     * The text of a guard that asks about passages: [block] comes before the quoted passages, [ask] after them, and
     * [ended] before the passages that the user sees at the limit.
     */
    data class Question(
        val block: String,
        val ask: String,
        val ended: String
    )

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

    /**
     * The decision on [findings] when the agent tries to end a turn. Once a question has blocked, it leaves out the
     * [skipped] findings, since the next attempt answers the block.
     */
    fun decide(
        findings: List<String>,
        stopHookActive: Boolean,
        skipped: List<String> = emptyList()
    ): Decision {
        // ADR-003 the count continues while stop_hook_active is set, also when the agent goes on after an allowed end
        val state = if (stopHookActive) read() else null
        val count = state?.blocks ?: 0
        val asked = state?.asked.orEmpty()
        // ADR-019 a question blocks only for passages that no earlier block quoted, and an answer may name reasons
        val answer = if (asked.isEmpty()) emptyList() else skipped
        val fresh =
            if (question == null) {
                findings
            } else {
                findings.distinct().filter { fingerprint(listOf(it)) !in asked && it !in answer }
            }
        val fingerprint = fingerprint(findings)
        val allowed =
            fresh.isEmpty() || count >= maxBlocks || (question == null && state?.fingerprint == fingerprint)
        if (allowed && state == null) Files.deleteIfExists(stateFile)
        return when {
            fresh.isEmpty() -> {
                Decision.Allow(null)
            }

            allowed -> {
                Decision.Allow(ended(fresh))
            }

            else -> {
                write(State(count + 1, fingerprint, asked + fresh.map { fingerprint(listOf(it)) }))
                Decision.Block(blocked(fresh))
            }
        }
    }

    private fun ended(findings: List<String>): String =
        if (question == null) {
            "code-slop: the turn ended with findings in $subject (${findings.size}):\n" + findings.joinToString("\n")
        } else {
            "code-slop: ${question.ended} (${findings.size}):\n" + findings.joinToString("\n") { "- $it" }
        }

    private fun blocked(findings: List<String>): String =
        if (question == null) {
            "code-slop: findings in $subject (${findings.size}). $advice:\n" + findings.joinToString("\n")
        } else {
            "code-slop: ${question.block} (${findings.size}):\n" + findings.joinToString("\n") { "- $it" } +
                "\n${question.ask}"
        }

    private data class State(
        val blocks: Int,
        val fingerprint: String,
        val asked: List<String> = emptyList()
    )

    private fun read(): State? {
        val values =
            if (Files.isRegularFile(stateFile)) {
                Files.readAllLines(stateFile).associate { it.substringBefore('=') to it.substringAfter('=') }
            } else {
                emptyMap()
            }
        val asked = values["asked"].orEmpty().split(',').filter { it.isNotEmpty() }
        return values["blocks"]?.toIntOrNull()?.let { State(it, values["fingerprint"].orEmpty(), asked) }
    }

    private fun write(state: State) {
        Files.createDirectories(stateFile.parent)
        Files.writeString(
            stateFile,
            "blocks=${state.blocks}\nfingerprint=${state.fingerprint}\nasked=${state.asked.joinToString(",")}\n"
        )
    }

    private fun fingerprint(findings: List<String>): String =
        MessageDigest
            .getInstance("SHA-256")
            .digest(findings.sorted().joinToString("\n").toByteArray())
            .joinToString("") { "%02x".format(it) }

    companion object {
        const val DEFAULT_MAX_BLOCKS = 3

        /** The limit `[hook] stop-blocks`, which the Stop hook and the text hooks share (ADR 003). */
        fun maxBlocks(config: Config): Int = config.int("hook.stop-blocks") ?: DEFAULT_MAX_BLOCKS

        /** The state file of session [sessionId] below the common Git directory [commonDir] of a repository. */
        fun stateFile(
            commonDir: Path,
            sessionId: String?
        ): Path = Session.stateDir(commonDir).resolve("${Session.STOP_PREFIX}${Session.name(sessionId)}")
    }
}

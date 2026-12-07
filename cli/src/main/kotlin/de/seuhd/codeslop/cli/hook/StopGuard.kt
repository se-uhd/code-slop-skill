package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.config.Config
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest

/**
 * Decides whether the Stop hook blocks the end of a turn, and keeps it from blocking forever. It blocks while the
 * files that the session edited have findings, with three limits. A Stop event without `stop_hook_active` starts a new
 * count, and a repeated block needs findings that differ from the previous block. At most [maxBlocks] blocks follow a
 * prompt of the user, none with a limit of 0 or less. ADR 003 gives the protocol, and `StopHook.tla` checks it. With a
 * [question], the guard asks about passages instead, and only about those that no block quoted since a prompt. After
 * its first block, it also skips the passages that a call names as skipped, such as those that name a reason.
 */
class StopGuard(
    private val stateFile: Path,
    private val maxBlocks: Int,
    private val exemption: String = "code-slop: allow <key> <reason>",
    private val subject: String = "the files that the turn edited or in the baseline",
    private val advice: String =
        "Fix each one as its message says. For a justified case of a rule that accepts an exemption, add the comment " +
            "`$exemption` on the line or above it, in Markdown `<!-- $exemption -->`",
    private val question: Question? = null
) {
    /**
     * The words of a guard that asks about passages: the [block] before the quoted passages, the [ask] after them, and
     * the [ended] before the passages that the user gets at the limit.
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
     * The decision on [findings] at an attempt to end a turn. A question leaves out the findings of [skipped] in the
     * answer to its block, which is a later attempt after a block of the question.
     */
    fun decide(
        findings: List<String>,
        stopHookActive: Boolean,
        skipped: List<String> = emptyList()
    ): Decision {
        // ADR-003 the count goes on while stop_hook_active is set, also in a run that goes on after an allowed end
        val state = if (stopHookActive) read() else null
        val count = state?.blocks ?: 0
        val asked = state?.asked.orEmpty()
        // ADR-019 a question blocks only for the passages that no earlier block quoted, and an answer names reasons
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

        /** The limit of `[hook] stop-blocks`, which the Stop hook and the hooks of the texts share (ADR 003). */
        fun maxBlocks(config: Config): Int = config.int("hook.stop-blocks") ?: DEFAULT_MAX_BLOCKS

        /** The state file of the session [sessionId] in the common Git directory [commonDir] of a repository. */
        fun stateFile(
            commonDir: Path,
            sessionId: String?
        ): Path = Session.stateDir(commonDir).resolve("${Session.STOP_PREFIX}${Session.name(sessionId)}")
    }
}

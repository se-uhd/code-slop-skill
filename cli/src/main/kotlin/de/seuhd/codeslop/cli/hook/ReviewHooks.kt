package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.config.Config
import java.nio.file.Path

/**
 * The hooks of ADR 016 in a turn that requires review records: the [PushGuard] before a shell command, and the
 * [PushWatch] at the start of a turn and after a shell command. They apply also where only the upstream commit of the
 * branch requires the records, so that a commit of the agent cannot turn them off. [worktrees] are the worktrees.
 */
class ReviewHooks(
    private val worktrees: Worktrees
) {
    /** The decision of the guard on the shell command of [event], or null when the guard lets it run. */
    fun beforeShell(event: HookEvent): TextGuard.Decision? {
        val root = worktrees.of(event.cwd) ?: worktrees.project?.let(worktrees::of)
        return if (event.tool in SHELLS) root?.let { guard(event, it) } else null
    }

    /**
     * The output after the tool call of [event] with the [result] of its checks. After a shell command, it adds the
     * notes of the [PushWatch] of the worktree of the event for the agent and the user. A note stays in the state of
     * the [PushWatch] until an output with exit code 0 gives it to the user as `systemMessage`.
     */
    fun afterTool(
        event: HookEvent,
        result: CheckResult
    ): HookOutput {
        val watch = if (event.tool in SHELLS) watch(event) else null
        val notes = watch?.notes().orEmpty()
        val output = HookOutput.of(result + CheckResult(notes = notes), event.name, notes)
        if (output.exitCode == CheckResult.EXIT_CLEAN) watch?.shown(notes)
        return output
    }

    /** Records the state of the hooks at the start of a turn in [root], whose configuration [config] is the turn's. */
    fun started(
        root: Path,
        config: Config
    ) {
        val common = worktrees.commonDir(root)
        if (required(root, config, worktrees::committed) || PushWatch.audited(root, common)) {
            PushWatch(root, config, common).start()
        }
    }

    /**
     * The [PushWatch] of the worktree of [event], or null in a turn that requires no review records and in a repository
     * that the check has never seen. Where the check ran before, it reads each new push by the rules of its old commit.
     */
    fun watch(event: HookEvent): PushWatch? {
        val root = worktrees.of(event.cwd) ?: worktrees.project?.let(worktrees::of) ?: return null
        val config = worktrees.config(root, worktrees.session(root, event.sessionId).read())
        val required = required(root, config, worktrees::committed)
        val common = worktrees.commonDir(root)
        return if (required || PushWatch.audited(root, common)) PushWatch(root, config, common) else null
    }

    private fun guard(
        event: HookEvent,
        root: Path
    ): TextGuard.Decision? {
        val record = worktrees.session(root, event.sessionId).read()
        val configOf = { tree: Path -> worktrees.config(tree, record) }
        val required = required(root, configOf(root), worktrees::committed)
        return if (required) PushGuard(worktrees, root, configOf).decide(event) else null
    }

    companion object {
        /** The upstream commit of the branch, whose configuration the hooks of ADR 016 read beside the turn's. */
        const val UPSTREAM = "@{upstream}"
        private const val REQUIRED = "review.required"
        private val SHELLS = setOf("bash", "powershell")

        /**
         * Whether [config] of the turn or the upstream commit of the branch of [root] requires review records. The
         * function [committed] reads the configuration of a commit.
         */
        fun required(
            root: Path,
            config: Config,
            committed: (Path, String) -> Config = Config::committed
        ): Boolean = config.bool(REQUIRED) == true || committed(root, UPSTREAM).bool(REQUIRED) == true
    }
}

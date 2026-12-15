package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.review.ReviewConfig
import java.nio.file.Path

/**
 * The ADR 016 hooks for a turn that requires review records: [ShellGuard] before a shell command or an edit tool, and
 * [PushWatch] at the start of a turn and after a shell command. They apply where the prompt of the turn decided so
 * ([guarded]). [applies] also reads the commits of [ReviewRequirement.deciding], so that neither a commit by the agent
 * nor an old branch turns them off. [worktrees] finds the worktree of an event.
 */
class ReviewHooks(
    private val worktrees: Worktrees
) {
    /** The guard's decision on the shell command or the edit tool of [event], or null when the call may run. */
    fun beforeTool(event: HookEvent): TextGuard.Decision? {
        val root = worktrees.of(event.cwd) ?: worktrees.project?.let(worktrees::of)
        val guarded = event.tool in ShellGuard.SHELLS || event.tool in ShellGuard.EDITS
        return if (guarded) root?.let { guard(event, it) } else null
    }

    /**
     * The output after the tool call of [event], with the [result] of its checks. After a shell command, it adds the
     * [PushWatch] notes for the worktree of [event], for the agent and the user. A note stays in the [PushWatch] state
     * until an output with exit code 0 shows it to the user as `systemMessage`.
     */
    fun afterTool(
        event: HookEvent,
        result: CheckResult
    ): HookOutput {
        val watch = if (event.tool in ShellGuard.SHELLS) watch(event) else null
        val notes = watch?.notes().orEmpty()
        val output = HookOutput.of(result + CheckResult(notes = notes), event.name, notes)
        if (output.exitCode == CheckResult.EXIT_CLEAN) watch?.shown(notes)
        return output
    }

    /**
     * Starts the [PushWatch] of a turn in [root] where the guard applies, as the prompt decided in [guarded], or where
     * the watch checked a turn before. [config] is the configuration of the turn.
     */
    fun started(
        root: Path,
        config: Config,
        guarded: Boolean
    ) {
        // ADR-016 a value of the wrong type stops the prompt hook with an error after the mark, which the user sees
        config.bool(ReviewConfig.REQUIRED)
        if (guarded || PushWatch.audited(root)) PushWatch(root, config) { guarded }.start()
    }

    /**
     * The [PushWatch] for the worktree of [event], or null where the guard does not apply and the watch has no state
     * file in the repository. Where the check ran before, it reads each new push by the rules of its old commit.
     */
    fun watch(event: HookEvent): PushWatch? {
        val root = worktrees.of(event.cwd) ?: worktrees.project?.let(worktrees::of) ?: return null
        val record = worktrees.session(root, event.sessionId).read()
        val guarded by lazy { guarded(root, record) }
        return if (PushWatch.audited(root) || guarded) PushWatch(root, record.config(root)) { guarded } else null
    }

    private fun guard(
        event: HookEvent,
        root: Path
    ): TextGuard.Decision? {
        val record = worktrees.session(root, event.sessionId).read()
        return if (guarded(root, record)) ShellGuard(worktrees, root, record::config).decide(event) else null
    }

    companion object {
        /**
         * Whether the ADR 016 hooks apply to the turn of [record] in [root]: unless the prompt of the turn marked it as
         * one without them ([Session.Record.unguarded]). [applies] decides for a record that no prompt started.
         */
        fun guarded(
            root: Path,
            record: Session.Record
        ): Boolean = !record.unguarded && (record.configs.isNotEmpty() || applies(root, record.file(root)))

        /**
         * Whether the ADR 016 hooks apply in [root] to a turn with the configuration [file]: where it or a commit of
         * [ReviewRequirement.deciding] requires review records.
         */
        fun applies(
            root: Path,
            file: Session.Committed
        ): Boolean =
            ReviewRequirement.requires(file.config(root)) ||
                ReviewRequirement.deciding(root).values.any(ReviewRequirement::requires)
    }
}

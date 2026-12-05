package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.config.Config
import java.nio.file.Path

/**
 * The hooks of ADR 016 in a turn that requires review records: the [PushGuard] before a shell command, and the
 * [PushWatch] at the start of a turn and after a shell command. The guard applies also where only the upstream commit
 * of the branch requires the records, so that a commit of the agent cannot turn it off. [worktrees] are the worktrees.
 */
class ReviewHooks(
    private val worktrees: Worktrees
) {
    /** The decision of the guard on the shell command of [event], or null when the guard lets it run. */
    fun beforeShell(event: HookEvent): TextGuard.Decision? {
        val root = worktrees.of(event.cwd) ?: worktrees.project?.let(worktrees::of)
        return if (event.tool in SHELLS) root?.let { guard(event, it) } else null
    }

    /** The notes after the shell command of [event]: a change of the hooks and each push without a review record. */
    fun afterShell(event: HookEvent): List<String> {
        val root = if (event.tool in SHELLS) project(event.cwd) else null
        val config = root?.let { worktrees.session(it, event.sessionId).read().config(it) }
        return if (root != null && config?.bool(REQUIRED) == true) PushWatch(root).notes() else emptyList()
    }

    /** Records the state of the hooks at the start of a turn in [root], whose configuration [config] is the turn's. */
    fun started(
        root: Path,
        config: Config
    ) {
        if (config.bool(REQUIRED) == true) PushWatch(project(root) ?: root).start()
    }

    private fun guard(
        event: HookEvent,
        root: Path
    ): TextGuard.Decision? {
        val record = worktrees.session(root, event.sessionId).read()
        val required =
            record.config(root).bool(REQUIRED) == true || Config.committed(root, UPSTREAM).bool(REQUIRED) == true
        return if (required) PushGuard(worktrees, root, record::config).decide(event) else null
    }

    private fun project(dir: Path): Path? = worktrees.project?.let(worktrees::of) ?: worktrees.of(dir)

    private companion object {
        const val REQUIRED = "review.required"
        const val UPSTREAM = "@{upstream}"
        private val SHELLS = setOf("bash", "powershell")
    }
}

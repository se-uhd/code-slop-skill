package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.util.Git
import java.nio.file.Files
import java.nio.file.Path

/**
 * What the guard could not see (ADR 016), for the worktree [root] with the configuration [config] of the turn. It names
 * a change of the hooks of a push that stops Git from running the vendored hook, and each push in the reflogs of
 * `refs/remotes/` without a review record ([PushReflogs]). The state file `guard` in the directory of code-slop holds
 * the state of the hooks of each worktree and the last entry that it read of each reflog. It also keeps each note that
 * no output has shown the user yet. Parallel sessions share the file.
 */
class PushWatch(
    private val root: Path,
    private val config: Config
) {
    private val common: Path = Git.commonDir(root) ?: root.resolve(".git")
    private val dir: Path = Session.stateDir(common)
    private val file: Path = dir.resolve(FILE)

    /** The directory in which Git looks for the hooks of [worktree], and the hash of each hook of a push or `-`. */
    fun hooks(worktree: Path = root): String {
        val used = Git.run(worktree, "rev-parse", "--path-format=absolute", "--git-path", "hooks").orEmpty()
        val hashes =
            HOOKS.map { name ->
                val hook = Path.of(used).resolve(name)
                if (Files.isRegularFile(hook) && Files.isExecutable(hook)) {
                    Git.run(worktree, "hash-object", "--no-filters", "--", hook.toString()) ?: "-"
                } else {
                    "-"
                }
            }
        return (listOf(used) + hashes).joinToString("|")
    }

    /**
     * Records the hooks of each worktree at the start of a turn, and keeps a note of each change since the last check.
     * It keeps the entries of the reflogs, so that the next check names a push between two turns, and starts at the
     * last entry of each reflog when the state file is missing.
     */
    fun start() =
        StateFiles.locked(dir, LOCK) {
            val state = read()
            val hooks = worktrees().associate { it.toString() to hooks(it) }
            val changed =
                hooks.mapNotNull { (worktree, now) ->
                    state?.hooks?.get(worktree)?.let { changed(Path.of(worktree), it, now) }
                }
            val logs = state?.logs ?: PushReflogs(root, common).lasts
            write(State(hooks, logs, (state?.notes.orEmpty() + changed).distinct()))
        }

    /**
     * The notes after a shell command and at the end of a turn. These are the notes that no output has shown the user
     * yet, a change of the hooks of [root] since the last check, and each new push that no review record covers. They
     * stay in the state file until [shown] removes them.
     */
    fun notes(): List<String> =
        StateFiles.locked(dir, LOCK) {
            val state = read()
            val now = hooks()
            val changed = state?.hooks?.get(root.toString())?.let { changed(root, it, now) }
            val reflogs = PushReflogs(root, common)
            val pushes = state?.let { reflogs.notes(it.logs) }.orEmpty()
            val notes = (state?.notes.orEmpty() + listOfNotNull(changed) + pushes).distinct()
            write(State(state?.hooks.orEmpty() + (root.toString() to now), reflogs.lasts, notes))
            notes
        }

    /** Removes the [notes] that an output gave the user as `systemMessage` from the state file. */
    fun shown(notes: List<String>) {
        if (notes.isEmpty()) return
        StateFiles.locked(dir, LOCK) {
            read()?.let { write(it.copy(notes = it.notes - notes.toSet())) }
        }
    }

    private data class State(
        val hooks: Map<String, String>,
        val logs: Map<String, PushReflogs.Last>,
        val notes: List<String>
    )

    private fun changed(
        worktree: Path,
        before: String,
        after: String
    ): String? {
        val problem = if (before == after) null else PushHooks.problem(worktree, worktree, config, null)
        return problem?.let {
            "code-slop: the hooks of a push in $worktree changed from $before to $after (the directory of the hooks, " +
                "then the hashes of pre-push and code-slop-pre-push), and Git no longer runs the vendored hook: " +
                "$it. A push can thus skip the check of the review records (ADR 016). Restore the hooks, or tell the " +
                "user why they changed."
        }
    }

    private fun worktrees(): List<Path> =
        (Git.worktreeHeads(root).keys.map(Path::of) + root).distinct().filter { Files.isDirectory(it) }

    private fun read(): State? {
        val lines = runCatching { Files.readAllLines(file) }.getOrNull() ?: return null
        val fields = lines.map { it.split('\t') }
        val hooks = fields.filter { it.size == HOOK_FIELDS && it[0] == HOOKS_KEY }.associate { it[1] to it[2] }
        val logs =
            fields
                .filter { it.size == LOG_FIELDS && it[0] == LOG_KEY }
                .mapNotNull { line -> line[3].toLongOrNull()?.let { line[1] to PushReflogs.Last(line[2], it) } }
                .toMap()
        val notes = fields.filter { it.size == NOTE_FIELDS && it[0] == NOTE_KEY }.map { unescape(it[1]) }
        return State(hooks, logs, notes)
    }

    private fun write(state: State) {
        val lines =
            state.hooks.map { (worktree, hooks) -> "$HOOKS_KEY\t$worktree\t$hooks" } +
                state.logs.map { (log, last) -> "$LOG_KEY\t$log\t${last.commit}\t${last.time}" } +
                state.notes.map { "$NOTE_KEY\t${escape(it)}" }
        StateFiles.replace(file, lines.joinToString("") { "$it\n" })
    }

    private fun escape(note: String): String =
        note
            .replace("\\", "\\\\")
            .replace("\n", "\\n")
            .replace("\r", "\\r")
            .replace("\t", "\\t")

    private fun unescape(text: String): String =
        Regex("""\\(.)""").replace(text) { match ->
            when (match.groupValues[1]) {
                "n" -> "\n"
                "r" -> "\r"
                "t" -> "\t"
                else -> match.groupValues[1]
            }
        }

    private companion object {
        const val FILE = "guard"
        const val LOCK = "guard.lock"
        const val HOOKS_KEY = "hooks"
        const val LOG_KEY = "log"
        const val NOTE_KEY = "note"
        const val HOOK_FIELDS = 3
        const val LOG_FIELDS = 4
        const val NOTE_FIELDS = 2
        private val HOOKS = listOf("pre-push", "code-slop-pre-push")
    }
}

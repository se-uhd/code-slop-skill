package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.review.PushCheck
import de.seuhd.codeslop.cli.util.Git
import java.nio.file.Files
import java.nio.file.Path

/**
 * What the guard could not see (ADR 016). After each shell command, it names a change of the hooks of a push in the
 * worktree [root]. After each shell command and at the end of a turn, it names each push in the reflogs of
 * `refs/remotes/` whose commits no review record covers. The state file `guard` in the directory of code-slop holds the
 * state of the hooks on its first line, which the launcher compares, and the lines of each reflog that it has read.
 * Parallel sessions share the file, so that one of them names each push.
 */
class PushWatch(
    private val root: Path
) {
    private val common: Path = Git.commonDir(root) ?: root.resolve(".git")
    private val dir: Path = Session.stateDir(common)
    private val file: Path = dir.resolve(FILE)
    private val logs: Path = common.resolve("logs").resolve(REMOTES)

    /** The directory in which Git looks for the hooks, and the hash of each hook of a push or `-`. */
    fun hooks(): String {
        val used = Git.run(root, "rev-parse", "--path-format=absolute", "--git-path", "hooks").orEmpty()
        val hashes =
            HOOKS.map { name ->
                val hook = Path.of(used).resolve(name)
                if (Files.isRegularFile(hook) && Files.isExecutable(hook)) {
                    Git.run(root, "hash-object", "--no-filters", "--", hook.toString()) ?: "-"
                } else {
                    "-"
                }
            }
        return (listOf(used) + hashes).joinToString("|")
    }

    /**
     * Records the state of the hooks at the start of a turn. It keeps the counts of the reflogs, so that a push between
     * two turns is named in the next one, and starts them at the current length when the state file is missing.
     */
    fun start() =
        StateFiles.locked(dir, LOCK) {
            val state = read()
            write(hooks(), state?.counts ?: lengths())
        }

    /**
     * The notes after a shell command, or at the end of a turn with [stop]. They name a change of the hooks since the
     * last check, and each new push in the reflogs that the review records do not cover.
     */
    fun notes(stop: Boolean = false): List<String> =
        StateFiles.locked(dir, LOCK) {
            val state = read()
            val hooks = hooks()
            val lengths = lengths()
            val counts = state?.counts ?: lengths
            val changed =
                if (!stop && state != null && state.hooks != hooks) listOf(changed(state.hooks, hooks)) else emptyList()
            val pushes = lengths.flatMap { (log, length) -> pushes(log, counts[log] ?: 0, length) }
            write(if (stop) state?.hooks ?: hooks else hooks, lengths)
            changed + pushes.mapNotNull(::uncovered)
        }

    private data class State(
        val hooks: String,
        val counts: Map<String, Int>
    )

    private data class Push(
        val ref: String,
        val old: String,
        val new: String
    )

    private fun changed(
        before: String,
        after: String
    ): String =
        "code-slop: the shell command changed the hooks of a push, from $before to $after (the directory of the " +
            "hooks, then the hashes of pre-push and code-slop-pre-push). Git may no longer check a push with the " +
            "review records (ADR 016). Restore the hooks, or tell the user why they changed."

    private fun pushes(
        log: String,
        from: Int,
        length: Int
    ): List<Push> {
        if (length <= from) return emptyList()
        val lines = runCatching { Files.readAllLines(logs.resolve(log)) }.getOrDefault(emptyList())
        return lines.drop(from).take(length - from).mapNotNull { line ->
            val fields = line.substringBefore('\t').split(' ')
            val message = line.substringAfter('\t', "")
            if (fields.size < 2 ||
                !message.startsWith(PUSH_MESSAGE)
            ) {
                null
            } else {
                Push("$REMOTES/$log", fields[0], fields[1])
            }
        }
    }

    private fun uncovered(push: Push): String? {
        val base = (push.old.takeUnless(::zero) ?: default(push.ref))?.takeUnless { zero(push.new) }
        val result = base?.let { runCatching { PushCheck(root).range("$it..${push.new}") }.getOrNull() }
        val problems = result?.let { it.violations.map { violation -> violation.message } + it.failures }.orEmpty()
        return if (problems.isEmpty()) {
            null
        } else {
            "code-slop: a push moved ${push.ref} to ${push.new.take(SHORT)} without a review record that covers it, " +
                "such as with git push --no-verify or from a script (ADR 016): ${problems.joinToString("; ")}"
        }
    }

    private fun default(ref: String): String? {
        val remote = ref.removePrefix("$REMOTES/").substringBefore('/')
        return listOf("HEAD", "main", "master").firstNotNullOfOrNull { name ->
            Git.run(root, "rev-parse", "-q", "--verify", "$REMOTES/$remote/$name^{commit}")
        }
    }

    private fun lengths(): Map<String, Int> {
        if (!Files.isDirectory(logs)) return emptyMap()
        return Files.walk(logs).use { paths ->
            paths
                .filter { Files.isRegularFile(it) }
                .toList()
                .associate { path ->
                    logs.relativize(path).toString() to runCatching { Files.readAllLines(path).size }.getOrDefault(0)
                }
        }
    }

    private fun read(): State? {
        val lines = runCatching { Files.readAllLines(file) }.getOrNull().orEmpty()
        val counts =
            lines.drop(1).mapNotNull { line ->
                line.substringBefore('\t').toIntOrNull()?.let { line.substringAfter('\t') to it }
            }
        return lines.firstOrNull()?.removePrefix(HOOKS_PREFIX)?.let { State(it, counts.toMap()) }
    }

    private fun write(
        hooks: String,
        counts: Map<String, Int>
    ) {
        val lines = listOf("$HOOKS_PREFIX$hooks") + counts.map { (log, count) -> "$count\t$log" }
        StateFiles.replace(file, lines.joinToString("\n", postfix = "\n"))
    }

    private fun zero(commit: String): Boolean = commit.all { it == '0' }

    private companion object {
        const val FILE = "guard"
        const val LOCK = "guard.lock"
        const val HOOKS_PREFIX = "hooks "
        const val REMOTES = "refs/remotes"
        const val PUSH_MESSAGE = "update by push"
        const val SHORT = 12
        private val HOOKS = listOf("pre-push", "code-slop-pre-push")
    }
}

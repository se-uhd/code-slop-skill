package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.review.PushCheck
import de.seuhd.codeslop.cli.util.Git
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.invariantSeparatorsPathString

/**
 * A snapshot of the `refs/remotes/` reflogs in the common Git directory [common] of the worktree [root], taken when the
 * object is created (ADR 016). Names each push after a given entry if no review record covers its commits, and reads
 * the range of the push as `pre-push` does, from the refs and the objects in the clone.
 */
class PushReflogs(
    private val root: Path,
    common: Path
) {
    private val logs: Path = common.resolve("logs").resolve(REMOTES)
    private val entries: Map<String, List<Entry>> = read()

    // ADR-016 without remotes, the list holds one empty name, which matches no reflog path
    private val remotes: List<String> by lazy { Git.run(root, "remote")?.lines().orEmpty() }

    /** The last entry of each reflog, by the name of its ref without `refs/remotes/`, such as `origin/main`. */
    val lasts: Map<String, Last> =
        entries.mapNotNull { (log, list) -> list.lastOrNull()?.let { log to Last(it.new, it.time) } }.toMap()

    /** The last reflog entry that a check has read: its new commit and its time. */
    data class Last(
        val commit: String,
        val time: Long
    )

    /** Notes each push after the entries [read] that no review record covers or that could not be checked. */
    fun notes(read: Map<String, Last>): List<String> {
        val pushes = entries.flatMap { (log, list) -> after(list, read[log]).mapNotNull { push(log, it) } }
        return pushes.groupBy { it.remote to it.time }.values.flatMap(::audit)
    }

    private data class Entry(
        val old: String,
        val new: String,
        val time: Long,
        val message: String
    )

    private data class Push(
        val remote: String,
        val branch: String,
        val old: String,
        val new: String,
        val time: Long
    ) {
        val ref: String get() = "$REMOTES/$remote/$branch"
    }

    private fun read(): Map<String, List<Entry>> =
        if (Git.run(root, "rev-parse", "--show-ref-format") == REFTABLE) reftable(root) else files()

    private fun files(): Map<String, List<Entry>> {
        if (!Files.isDirectory(logs)) return emptyMap()
        return Files.walk(logs).use { paths ->
            paths
                .filter { Files.isRegularFile(it) }
                .toList()
                .associate { path ->
                    val lines = runCatching { Files.readAllLines(path) }.getOrDefault(emptyList())
                    logs.relativize(path).invariantSeparatorsPathString to lines.mapNotNull(::entry)
                }
        }
    }

    private fun entry(line: String): Entry? {
        val fields = line.substringBefore('\t').split(' ')
        val time = fields.getOrNull(fields.size - 2)?.toLongOrNull()
        return if (fields.size < MIN_FIELDS || time == null) {
            null
        } else {
            Entry(fields[0], fields[1], time, line.substringAfter('\t', ""))
        }
    }

    // ADR-016 a reflog that was deleted and created again lacks the last entry, so every entry from that time on counts
    // as new
    private fun after(
        list: List<Entry>,
        last: Last?
    ): List<Entry> {
        if (last == null) return list
        val index = list.indexOfLast { it.new == last.commit && it.time == last.time }
        return if (index >= 0) list.drop(index + 1) else list.filter { it.time >= last.time }
    }

    private fun push(
        log: String,
        entry: Entry
    ): Push? {
        if (!entry.message.startsWith(PUSH_MESSAGE) || zero(entry.new)) return null
        val remote = remotes.filter { log.startsWith("$it/") }.maxByOrNull { it.length } ?: log.substringBefore('/')
        return Push(remote, log.removePrefix("$remote/"), entry.old, entry.new, entry.time)
    }

    // ADR-016 the entries of one remote with the same time come from one push, and advertised(batch) gives the remote
    // refs before that push
    private fun audit(batch: List<Push>): List<String> {
        val check = PushCheck(root, local = true)
        val refs = advertised(batch)
        return batch.mapNotNull { push ->
            val update = PushCheck.Update(push.ref, push.new, "refs/heads/${push.branch}", push.old)
            val result =
                runCatching { check.check(update, refs, push.remote) }
                    .getOrElse { CheckResult(failures = listOf("the check failed: $it")) }
            note(push, result)
        }
    }

    private fun note(
        push: Push,
        result: CheckResult
    ): String? {
        val moved = "a push moved ${push.ref} to ${push.new.take(SHORT)}"
        val skipped = "for example through git push --no-verify or a script (ADR 016)"
        return when {
            result.violations.isNotEmpty() -> {
                "code-slop: $moved without a review record that covers it, $skipped: " +
                    (result.violations.map { it.message } + result.failures).joinToString("; ")
            }

            result.failures.isNotEmpty() -> {
                "code-slop: $moved, and its commits could not be checked against the review records, $skipped: " +
                    result.failures.joinToString("; ")
            }

            else -> {
                null
            }
        }
    }

    // ADR-016 the remote refs before the push, as RemoteCommits reads them: the unmoved refs below refs/remotes/, the
    // old commit of each moved ref, and HEAD by its target
    private fun advertised(batch: List<Push>): Map<String, String> {
        val prefix = "$REMOTES/${batch.first().remote}/"
        val moved = batch.map { it.branch }.toSet()
        val refs =
            Git
                .run(root, "for-each-ref", "--format=%(refname)%09%(objectname)%09%(symref)", prefix)
                ?.lines()
                ?.mapNotNull { line -> line.split('\t').takeIf { it.size == REF_FIELDS } }
                .orEmpty()
        val branches =
            refs
                .filter { (name, _, target) -> target.isEmpty() && name.removePrefix(prefix) !in moved + HEAD }
                .associate { (name, commit) -> "refs/heads/${name.removePrefix(prefix)}" to commit } +
                batch.filterNot { zero(it.old) }.associate { "refs/heads/${it.branch}" to it.old }
        val head =
            refs
                .firstOrNull { (name, _, target) -> name == "$prefix$HEAD" && target.startsWith(prefix) }
                ?.last()
                ?.removePrefix(prefix)
                ?.let { branches["refs/heads/$it"] }
        return branches + listOfNotNull(head?.let { HEAD to it })
    }

    private fun zero(commit: String): Boolean = commit.all { it == '0' }

    private companion object {
        const val REMOTES = "refs/remotes"
        const val HEAD = "HEAD"
        const val PUSH_MESSAGE = "update by push"
        const val MIN_FIELDS = 4
        const val REF_FIELDS = 3
        const val SHORT = 12
        const val REFTABLE = "reftable"

        // ADR-016 a line of `git log -g --date=unix --format=%H%x09%gD%x09%gs`: the new commit, the selector with the
        // ref and the time of the entry, such as refs/remotes/origin/main@{1797052782}, and the message. %ct would give
        // the time of the commit instead
        val LOGGED = Regex("""(\p{XDigit}+)\t([^\t]*)@\{(\d+)}\t(.*)""")

        // ADR-016 a reftable repository keeps no reflog files, so one Git process lists the entries of all refs, each
        // ref newest first. Git prints no old commit, which is the new commit of the entry before, or zeros for the
        // first entry. Without refs, git log would list the reflog of HEAD
        fun reftable(root: Path): Map<String, List<Entry>> {
            val refs = Git.run(root, "for-each-ref", "--format=%(refname)", "$REMOTES/")?.lines().orEmpty()
            val listed = refs.filter { it.isNotBlank() }
            val args = listOf("log", "-g", "--date=unix", "--format=%H%x09%gD%x09%gs", "--stdin", "--")
            val output = if (listed.isEmpty()) null else Git.exec(root, args, listed.joinToString("") { "$it\n" })
            val byRef =
                output
                    ?.takeIf { it.code == 0 }
                    ?.text
                    ?.lines()
                    .orEmpty()
                    .mapNotNull { LOGGED.matchEntire(it)?.destructured }
                    .groupBy({ it.component2() }) { Triple(it.component1(), it.component3(), it.component4()) }
            return listed.associate { ref ->
                val logged = byRef[ref].orEmpty().reversed()
                val entries =
                    logged.mapIndexedNotNull { index, (new, time, message) ->
                        val old = logged.getOrNull(index - 1)?.first ?: "0".repeat(new.length)
                        time.toLongOrNull()?.let { Entry(old, new, it, message) }
                    }
                ref.removePrefix("$REMOTES/") to entries
            }
        }
    }
}

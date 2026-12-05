package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.review.PushCheck
import de.seuhd.codeslop.cli.util.Git
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.invariantSeparatorsPathString

/**
 * The reflogs of `refs/remotes/` in the common Git directory [common] of the worktree [root], as they are when the
 * object is created (ADR 016). It names each push after a given entry whose commits no review record covers, and it
 * reads the range of the push as `pre-push` reads it.
 */
class PushReflogs(
    private val root: Path,
    common: Path
) {
    private val logs: Path = common.resolve("logs").resolve(REMOTES)
    private val entries: Map<String, List<Entry>> = read()
    private val remotes: List<String> by lazy {
        Git
            .run(root, "remote")
            ?.lines()
            ?.filter { it.isNotEmpty() }
            .orEmpty()
    }

    /** The last entry of each reflog, by its path below `logs/refs/remotes/`. */
    val lasts: Map<String, Last> =
        entries.mapNotNull { (log, list) -> list.lastOrNull()?.let { log to Last(it.new, it.time) } }.toMap()

    /** The last entry that a check has read of a reflog: its new commit and its time. */
    data class Last(
        val commit: String,
        val time: Long
    )

    /** A note for each push after the entries [read] that no review record covers, or whose range is unknown. */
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

    private fun read(): Map<String, List<Entry>> {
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

    // ADR-016 a reflog that was deleted and created again lacks the last entry, so its entries from its time are new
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

    // ADR-016 the pushes of one remote at one time came from one push, before which the remote had advertised(batch)
    private fun audit(batch: List<Push>): List<String> {
        val check = PushCheck(root)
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
        val skipped = "such as with git push --no-verify or from a script (ADR 016)"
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

    // ADR-016 the refs of the remote before the push, as RemoteCommits reads them. These are the refs of refs/remotes/
    // that the push did not move, the old commit of each ref that it moved, and HEAD by its target.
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
                ?.let { (_, _, target) -> branches["refs/heads/${target.removePrefix(prefix)}"] }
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
    }
}

package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.json.Json
import de.seuhd.codeslop.cli.review.PushCheck
import de.seuhd.codeslop.cli.review.RecordStore
import de.seuhd.codeslop.cli.review.ReviewConfig
import de.seuhd.codeslop.cli.review.Trees
import de.seuhd.codeslop.cli.util.Git
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.time.Instant

/**
 * The note at the end of a turn that the current branch of the worktree [root] waits for a review and a push (ADR 016):
 * at least `[review] remind-commits` unpushed commits, or an oldest unpushed commit older than `[review] remind-hours`.
 * It appears once per branch and session, and again when the count of unpushed commits doubles or 24 hours after the
 * last note. The file `reminders.json` in the common Git directory [common] keeps this state for parallel sessions.
 * The turn or the upstream commit of the branch turns the note on, as it turns on the guard.
 */
class Reminder(
    private val root: Path,
    common: Path = Git.commonDir(root) ?: root.resolve(".git"),
    private val now: () -> Instant = Instant::now
) {
    private val dir: Path = Session.stateDir(common)
    private val file: Path = dir.resolve(FILE)

    /**
     * The note for the session [sessionId] with the configuration [config] of the turn, or null without one. The
     * limits are the lower ones of the turn and of the upstream commit, of each that requires review records. The
     * function [committed] reads the configuration of a commit.
     */
    fun note(
        config: Config,
        sessionId: String?,
        committed: (Path, String) -> Config = Config::committed
    ): String? {
        val review =
            listOf(config, committed(root, ReviewHooks.UPSTREAM))
                .mapNotNull { runCatching { ReviewConfig(it) }.getOrNull()?.takeIf(ReviewConfig::required) }
                .reduceOrNull(ReviewConfig::stricter)
        val pending = review?.let(::pending)?.takeIf { shown(it.branch, it.count, Session.name(sessionId)) }
        return pending?.let(::text)
    }

    private data class Pending(
        val branch: String,
        val count: Int,
        val hours: Long,
        val base: String
    )

    private fun pending(review: ReviewConfig): Pending? {
        val branch = Git.run(root, "symbolic-ref", "-q", "--short", "HEAD")
        val upstream = Git.run(root, "rev-parse", "-q", "--verify", "@{upstream}")
        val excluded = upstream?.let { listOf("^$it") } ?: listOf("--not", "--remotes")
        val listed = branch?.let { Git.run(root, "rev-list", "HEAD", *excluded.toTypedArray()) }
        val commits = listed?.lines()?.filter { it.isNotEmpty() }.orEmpty()
        val oldest = commits.lastOrNull()
        val time = oldest?.let { Git.run(root, "log", "-1", "--format=%ct", it)?.toLongOrNull() }
        val hours = time?.let { Duration.between(Instant.ofEpochSecond(it), now()).toHours() }
        val base = upstream ?: oldest?.let { Git.run(root, "rev-parse", "-q", "--verify", "$it^") }
        val due = hours != null && (commits.size >= review.remindCommits || hours >= review.remindHours)
        return if (due && branch != null && base != null) Pending(branch, commits.size, hours, base) else null
    }

    private fun text(pending: Pending): String {
        val base = pending.base
        val count = pending.count
        val range = "${base.take(SHORT)}..HEAD"
        val check =
            runCatching { PushCheck(root).range("$base..HEAD") }
                .getOrElse { CheckResult(failures = listOf("the check of the review records failed: $it")) }
        val commands =
            check.violations
                .flatMap { violation -> COMMAND.findAll(violation.message).map { it.value }.toList() }
                .distinct()
        val problems = check.violations.map { it.message }.filterNot(COMMAND::containsMatchIn) + check.failures
        val review = commands.joinToString(", then ").takeIf { it.isNotEmpty() }?.let { "Review them first: $it." }
        val fix =
            problems
                .joinToString("; ")
                .takeIf {
                    it.isNotEmpty()
                }?.let { "Fix these problems first: ${it.removeSuffix(".")}." }
        val next = listOfNotNull(review, fix).joinToString(" ").ifEmpty { COVERED }
        val records = RecordStore(Trees(root)).all().first
        val cost = records.maxByOrNull { it.time }?.let { "The last review cost ${it.cost}." }.orEmpty()
        val commits = if (count == 1) "1 commit that is not pushed" else "$count commits that are not pushed"
        return "code-slop: the branch ${pending.branch} has $commits ($range), the oldest from ${pending.hours} " +
            "hours ago. Push in larger batches, each after one review (ADR 016). $next $cost".trimEnd()
    }

    private fun shown(
        branch: String,
        count: Int,
        session: String
    ): Boolean =
        StateFiles.locked(dir, LOCK) {
            val all = read()
            val last = all[branch]
            val time = now().epochSecond
            val show =
                last == null || session !in last.sessions || count >= 2 * last.count ||
                    time - last.time >= Duration.ofHours(AGAIN_HOURS).seconds
            if (show) {
                val sessions = ((last?.sessions.orEmpty() - session) + session).takeLast(MAX_SESSIONS)
                write(all + (branch to Note(count, time, sessions)))
            }
            show
        }

    private data class Note(
        val count: Int,
        val time: Long,
        val sessions: List<String>
    )

    private fun read(): Map<String, Note> {
        val values = runCatching { Json.parse(Files.readString(file)) }.getOrNull() as? Map<*, *> ?: return emptyMap()
        return values.entries
            .mapNotNull { (branch, value) ->
                val fields = value as? Map<*, *> ?: return@mapNotNull null
                val count = (fields["count"] as? Long)?.toInt() ?: return@mapNotNull null
                val time = fields["time"] as? Long ?: return@mapNotNull null
                val sessions = (fields["sessions"] as? List<*>).orEmpty().filterIsInstance<String>()
                branch.toString() to Note(count, time, sessions)
            }.toMap()
    }

    private fun write(notes: Map<String, Note>) {
        val json =
            notes.mapValues { (_, note) ->
                mapOf("count" to note.count, "time" to note.time, "sessions" to note.sessions)
            }
        StateFiles.replace(file, Json.write(json))
    }

    private companion object {
        const val FILE = "reminders.json"
        const val LOCK = "reminders.lock"
        const val SHORT = 12
        const val AGAIN_HOURS = 24L
        const val MAX_SESSIONS = 20
        const val COVERED = "The review records cover them, so push them."
        private val COMMAND = Regex("""adversarial-review-diff (--previous )?\S+""")
    }
}

package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.ConfigException
import de.seuhd.codeslop.cli.json.Json
import de.seuhd.codeslop.cli.review.Subagent
import de.seuhd.codeslop.cli.tests.BaselineGuard
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.time.Duration
import java.time.Instant

/**
 * The hook record of one session in the state directory of a repository. It holds the touched files (ADR 010), which
 * the edit tools of the session changed since the Stop hook last let a turn end. It also holds the HEAD of each
 * worktree that the session saw last, and the baseline and configuration at the start of the turn (ADR 012). For the
 * text hooks, it holds the refused texts and the findings in the last reply, and for review records the subagents of
 * the session (ADR 016). A lock file in the state directory serializes the hooks of parallel calls. [root] is the
 * worktree whose HEAD holds the configuration of a record that no prompt started.
 */
class Session(
    private val dir: Path,
    sessionId: String?,
    private val root: Path? = null
) {
    data class Record(
        /** The absolute paths of the touched files, in the order of their first edit. */
        val touched: List<String> = emptyList(),
        /** The HEAD commit of each worktree, keyed by its root, at the start of the turn or after a commit check. */
        val heads: Map<String, String> = emptyMap(),
        /** The baseline of the worktree of the turn at the start of the turn, keyed by its root. */
        val baselines: Map<String, BaselineGuard.State> = emptyMap(),
        /** The hash of every text that the hook refused before a tool call in the session, the newest last. */
        val refused: List<String> = emptyList(),
        /** The number of refusals before a tool call since the last user prompt, keyed by text kind. */
        val refusals: Map<String, Int> = emptyMap(),
        /** The outcome of each call by `tool_use_id` and texts until the next prompt, reused by the call's hooks. */
        val decisions: Map<String, String> = emptyMap(),
        /** The line and message of each finding in the replies of a turn, which the next prompt adds as a note. */
        val reply: List<String> = emptyList(),
        /** The HEAD commit of each worktree, keyed by its root, at the last user prompt, which starts the turn. */
        val starts: Map<String, String> = emptyMap(),
        /** The configuration file at HEAD at the last prompt, keyed by worktree root, with a null name for none. */
        val configs: Map<String, Committed> = emptyMap(),
        /**
         * The checks that the configuration at the start of the turn turns on, which the launcher reads, and
         * [REVIEW_CHECK] where the push guard applies to the turn.
         */
        val checks: List<String> = emptyList(),
        /** The subagents that the session started, for the witness of a review record (ADR 016). */
        val subagents: List<Subagent> = emptyList(),
        /** Whether the prompt marked the turn as one without the push guard ([mark]). Only [read] sets it. */
        val unguarded: Boolean = false
    ) {
        /** The HEAD commit of the worktree [root] at the start of the turn, or `HEAD` when the record lacks it. */
        fun start(root: Path): String = starts[root.toString()] ?: baselines[root.toString()]?.commit ?: "HEAD"

        /**
         * The configuration file of the worktree [root] in the turn: the one at HEAD at the last prompt, so that no
         * change in the turn affects it. Without a record of the prompt, it is the one at HEAD, which the hooks read
         * without a fetch (docs/design.md).
         */
        fun file(root: Path): Committed = configs[root.toString()] ?: ReviewRequirement.committedFile(root, start(root))

        /** The configuration of the worktree [root] in the turn, from its [file]. */
        fun config(root: Path): Config = file(root).config(root)

        /**
         * This record at the start of a turn in the worktree [root], with the HEAD commits [heads] of the worktrees and
         * the configuration [file] at HEAD of [root]. Its checks are those that [file] turns on, and the check review
         * where the push guard applies to the turn ([guarded]).
         */
        fun started(
            root: Path,
            heads: Map<String, String>,
            guarded: Boolean,
            file: Committed = ReviewRequirement.committedFile(root, "HEAD")
        ): Record =
            copy(
                starts = heads,
                configs = configs + (root.toString() to file),
                checks = checksOf(file.config(root), guarded)
            )
    }

    /**
     * The configuration file of a commit: its [name] and its [text], or neither when the commit has none. A file that
     * Git lists but cannot read without a fetch is [unreadable] and has neither.
     */
    data class Committed(
        val name: String?,
        val text: String?,
        val unreadable: Boolean = false
    ) {
        /**
         * The configuration of this file in the worktree [root]: [Config.UNREADABLE] for a file that Git cannot read,
         * and [Config.EMPTY] without a text.
         */
        fun config(root: Path): Config =
            when {
                unreadable -> Config.UNREADABLE
                name == null || text == null -> Config.EMPTY
                else -> Config.parse(root, name, text)
            }

        companion object {
            /** A configuration file that Git cannot read. */
            val UNREADABLE = Committed(null, null, unreadable = true)
        }
    }

    private val file = dir.resolve("$RECORD_PREFIX${name(sessionId)}.json")
    private val unguarded = dir.resolve("$RECORD_PREFIX${name(sessionId)}.unguarded")
    private val lock = dir.resolve("lock")

    /** The record, empty when the file does not exist, with [Record.unguarded]. Reading does not create the file. */
    fun read(): Record =
        (if (Files.exists(file)) locked { load() } else Record()).copy(unguarded = Files.exists(unguarded))

    /**
     * Changes the record with [change] under the lock and returns the new record. A new record that no prompt started
     * gets the checks of the configuration at HEAD of [root], which the launcher reads, decided before the lock.
     */
    fun update(change: (Record) -> Record): Record {
        val checks = if (root == null || Files.exists(file)) null else unstarted(root)
        return locked { store(change, checks) }
    }

    /** Changes the record with [change] at a prompt, which starts the record of the turn ([Record.started]). */
    fun start(change: (Record) -> Record): Record = locked { store(change, null) }

    /**
     * Marks for the launcher whether the push guard applies to the turn (ADR 016): where it does not, the file
     * `session-<id>.unguarded` exists. Only a prompt marks the turn, so that every hook of the turn reads its decision.
     */
    fun mark(guarded: Boolean) {
        if (guarded) {
            Files.deleteIfExists(unguarded)
        } else {
            Files.createDirectories(dir)
            Files.writeString(unguarded, "")
        }
    }

    // ADR-016 a new record that no prompt started gets the [checks] of HEAD, which the launcher reads
    private fun store(
        change: (Record) -> Record,
        checks: List<String>?
    ): Record {
        val changed = change(load())
        val record =
            if (checks != null && changed.configs.isEmpty() && changed != Record()) {
                changed.copy(checks = checks)
            } else {
                changed
            }
        if (record == Record()) {
            Files.deleteIfExists(file)
        } else {
            val temporary = Files.createTempFile(dir, "session", ".tmp")
            Files.writeString(temporary, Json.write(json(record)))
            Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        }
        return record
    }

    // ADR-016 the launcher hands the events of a check over when the record lists the check. The check review follows
    // the rule of the push guard, so that the witness works on an old branch
    private fun unstarted(root: Path): List<String> {
        val head = ReviewRequirement.committedFile(root, "HEAD")
        return checksOf(head.config(root), ReviewHooks.applies(root, head))
    }

    private fun json(record: Record): Map<String, Any?> =
        mapOf(
            "touched" to record.touched,
            "heads" to record.heads,
            "baselines" to
                record.baselines.mapValues { (_, state) ->
                    mapOf(
                        "commit" to state.commit,
                        "path" to state.path,
                        "text" to state.text,
                        "adopted" to state.adopted
                    )
                },
            "refused" to record.refused,
            "refusals" to record.refusals,
            "decisions" to record.decisions,
            "reply" to record.reply,
            "starts" to record.starts,
            "configs" to
                record.configs.mapValues { (_, file) ->
                    mapOf("name" to file.name, "text" to file.text) +
                        if (file.unreadable) mapOf(UNREADABLE to true) else emptyMap()
                },
            "checks" to record.checks,
            "subagents" to record.subagents.map { it.json() }
        )

    private fun load(): Record {
        val values = (runCatching { Json.parse(Files.readString(file)) }.getOrNull() as? Map<*, *>).orEmpty()
        val heads = (values["heads"] as? Map<*, *>).orEmpty().entries
        val baselines = (values["baselines"] as? Map<*, *>).orEmpty().entries
        return Record(
            strings(values["touched"]),
            heads.mapNotNull { (root, head) -> (head as? String)?.let { root.toString() to it } }.toMap(),
            baselines.mapNotNull { (root, state) -> state(state)?.let { root.toString() to it } }.toMap(),
            strings(values["refused"]),
            (values["refusals"] as? Map<*, *>)
                .orEmpty()
                .entries
                .mapNotNull { (kind, count) ->
                    (count as? Long)?.let { kind.toString() to it.toInt() }
                }.toMap(),
            (values["decisions"] as? Map<*, *>)
                .orEmpty()
                .entries
                .mapNotNull { (id, output) ->
                    (output as? String)?.let { id.toString() to it }
                }.toMap(),
            strings(values["reply"]),
            (values["starts"] as? Map<*, *>)
                .orEmpty()
                .entries
                .mapNotNull { (root, commit) -> (commit as? String)?.let { root.toString() to it } }
                .toMap(),
            (values["configs"] as? Map<*, *>)
                .orEmpty()
                .entries
                .mapNotNull { (root, file) ->
                    (file as? Map<*, *>)?.let {
                        root.toString() to
                            Committed(it["name"] as? String, it["text"] as? String, it[UNREADABLE] == true)
                    }
                }.toMap(),
            strings(values["checks"]),
            (values["subagents"] as? List<*>).orEmpty().mapNotNull(Subagent::of)
        )
    }

    private fun strings(value: Any?): List<String> = (value as? List<*>).orEmpty().filterIsInstance<String>()

    private fun state(value: Any?): BaselineGuard.State? {
        val fields = (value as? Map<*, *>).orEmpty()
        val path = fields["path"] as? String ?: return null
        val adopted = fields["adopted"] as? Boolean ?: true
        return BaselineGuard.State(fields["commit"] as? String, path, fields["text"] as? String, adopted)
    }

    private fun <T> locked(action: () -> T): T {
        Files.createDirectories(dir)
        return FileChannel.open(lock, StandardOpenOption.CREATE, StandardOpenOption.WRITE).use { channel ->
            channel.lock().use { action() }
        }
    }

    companion object {
        /** The file name prefixes of a session record and of a Stop guard state file ([StopGuard.stateFile]). */
        const val RECORD_PREFIX = "session-"
        const val STOP_PREFIX = "stop-"
        private val PREFIXES = listOf(RECORD_PREFIX, STOP_PREFIX)

        /** The name of the code-slop folder in the common Git directory, which [stateDir] returns. */
        const val FOLDER = "code-slop"

        /** The directory of the session records and Stop guard state files, shared by the worktrees of a repository. */
        fun stateDir(commonDir: Path): Path = commonDir.resolve(FOLDER)

        /** Deletes the session records and Stop guard state files in [dir] that have not changed for [age]. */
        fun prune(
            dir: Path,
            age: Duration = MAX_AGE
        ) {
            if (!Files.isDirectory(dir)) return
            val oldest = Instant.now().minus(age)
            Files.list(dir).use { files ->
                files
                    .filter { file -> PREFIXES.any { file.fileName.toString().startsWith(it) } }
                    .filter {
                        runCatching { Files.getLastModifiedTime(it).toInstant() < oldest }
                            .getOrDefault(false)
                    }.forEach { runCatching { Files.deleteIfExists(it) } }
            }
        }

        /**
         * The session ID [sessionId] reduced to characters that are safe in a file name, or `default` without an ID or
         * for an empty one, as the launcher names the files of the session.
         */
        fun name(sessionId: String?): String =
            sessionId
                ?.replace(Regex("[^A-Za-z0-9_-]"), "_")
                ?.take(MAX_SESSION_LENGTH)
                ?.takeIf { it.isNotEmpty() } ?: "default"

        /** The checks in `[session]` of `code-slop.toml`, each off by default. */
        val SESSION_CHECKS = listOf("briefs", "reports", "replies", "deferred-work")

        /** The check name for `[review] required`, with which the hooks witness the subagents of a review (ADR 016). */
        const val REVIEW_CHECK = "review"

        // ADR-016 the checks that the configuration [config] of the turn turns on, and the check review where the push
        // guard applies to the turn ([guarded]). A value of the wrong type turns only its own check off, so that the
        // record still holds the configuration of the turn
        private fun checksOf(
            config: Config,
            guarded: Boolean
        ): List<String> {
            val posts = on { config.bool("hook.posts") == true }
            return buildList {
                if (posts) add("posts")
                if (posts && on { PostTool.of(config).isNotEmpty() }) add("post-tools")
                addAll(SESSION_CHECKS.filter { check -> on { config.bool("session.$check") == true } })
                if (guarded) add(REVIEW_CHECK)
            }
        }

        private fun on(read: () -> Boolean): Boolean =
            try {
                read()
            } catch (_: ConfigException) {
                false
            }

        private const val MAX_SESSION_LENGTH = 80
        private const val UNREADABLE = "unreadable"
        private val MAX_AGE: Duration = Duration.ofDays(30)
    }
}

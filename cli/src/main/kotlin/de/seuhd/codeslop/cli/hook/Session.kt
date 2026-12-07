package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.config.Config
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
 * What the hook keeps about one session in the state directory of a repository. It keeps the files that the edit tools
 * of the session changed since the Stop hook last let a turn end, which ADR 010 calls the touched files. It also keeps
 * the HEAD of each worktree that the session saw last, the baseline, and the configuration at the start of the turn
 * (ADR 012). For the hooks of the texts, it keeps the texts that they refused and the findings in the last reply, and
 * for a review record the subagents of the session (ADR 016). A lock on one file of the state directory orders the
 * hooks of parallel calls.
 */
class Session(
    private val dir: Path,
    sessionId: String?
) {
    data class Record(
        /** The absolute paths of the touched files, in the order of their first edit. */
        val touched: List<String> = emptyList(),
        /** The commit at HEAD of each worktree by its root, at the start of the turn or after a commit check. */
        val heads: Map<String, String> = emptyMap(),
        /** The baseline of the worktree of the turn by its root, as the turn found it. */
        val baselines: Map<String, BaselineGuard.State> = emptyMap(),
        /** The hash of every text that the hook refused before a tool call in the session, the newest last. */
        val refused: List<String> = emptyList(),
        /** The refusals before a tool call since the last prompt of the user, by the key of the kind of text. */
        val refusals: Map<String, Int> = emptyMap(),
        /** The outcome of each call by its `tool_use_id` and texts until the next prompt, for the hooks of one call. */
        val decisions: Map<String, String> = emptyMap(),
        /** The line and the message of each finding in the last reply, which the next prompt gets as a note. */
        val reply: List<String> = emptyList(),
        /** The commit at HEAD of each worktree by its root at the last prompt of the user, which starts the turn. */
        val starts: Map<String, String> = emptyMap(),
        /** The configuration file of HEAD at the last prompt by the root of its worktree, without a name for none. */
        val configs: Map<String, Committed> = emptyMap(),
        /** The parts that the configuration of the start of the turn switches on, which the launcher reads. */
        val checks: List<String> = emptyList(),
        /** The subagents that the session started, for the witness of a review record (ADR 016). */
        val subagents: List<Subagent> = emptyList()
    ) {
        /** The commit at HEAD of the worktree [root] at the start of the turn, or HEAD without a record of it. */
        fun start(root: Path): String = starts[root.toString()] ?: baselines[root.toString()]?.commit ?: "HEAD"

        /**
         * The configuration of the worktree [root] in the turn, which is the one of HEAD at the last prompt, so that no
         * change in the turn affects it. Without a record of the prompt, it is the one of HEAD (docs/design.md), which
         * [committed] reads from a commit.
         */
        fun config(
            root: Path,
            committed: (Path, String) -> Config = Config::committed
        ): Config {
            val file = configs[root.toString()]
            return when {
                file == null -> committed(root, start(root))
                file.name == null || file.text == null -> Config.EMPTY
                else -> Config.parse(root, file.name, file.text)
            }
        }

        /**
         * This record at the start of a turn in the worktree [root], whose worktrees have the commits [heads] at HEAD:
         * the commits, the configuration [file] of HEAD of [root], and the parts that it switches on.
         */
        fun started(
            root: Path,
            heads: Map<String, String>,
            file: Pair<String, String>? = Config.committedFile(root)
        ): Record {
            val config = file?.let { (name, text) -> Config.parse(root, name, text) } ?: Config.EMPTY
            val posts = config.bool("hook.posts") == true
            val parts =
                buildList {
                    addAll(
                        listOfNotNull(
                            "posts".takeIf { posts },
                            "post-tools".takeIf { posts && PostTool.of(config).isNotEmpty() }
                        )
                    )
                    addAll(SESSION_PARTS.filter { config.bool("session.$it") == true })
                    addAll(listOfNotNull(REVIEW_PART.takeIf { config.bool("review.required") == true }))
                }
            return copy(
                starts = heads,
                configs = configs + (root.toString() to Committed(file?.first, file?.second)),
                checks = parts
            )
        }
    }

    /** The configuration file of a commit: its [name] and its [text], or neither when the commit has none. */
    data class Committed(
        val name: String?,
        val text: String?
    )

    private val file = dir.resolve("$RECORD_PREFIX${name(sessionId)}.json")
    private val lock = dir.resolve("lock")

    /** The record, or an empty one without a file, which a read does not create. */
    fun read(): Record = if (Files.exists(file)) locked { load() } else Record()

    /** Changes the record with [change] under the lock and returns the new record. */
    fun update(change: (Record) -> Record): Record =
        locked {
            val record = change(load())
            if (record == Record()) {
                Files.deleteIfExists(file)
            } else {
                val temporary = Files.createTempFile(dir, "session", ".tmp")
                Files.writeString(temporary, Json.write(json(record)))
                Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            }
            record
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
            "configs" to record.configs.mapValues { (_, file) -> mapOf("name" to file.name, "text" to file.text) },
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
                            Committed(it["name"] as? String, it["text"] as? String)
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
        /** The start of the name of a record, and of the state of the Stop guard in [StopGuard.stateFile]. */
        const val RECORD_PREFIX = "session-"
        const val STOP_PREFIX = "stop-"
        private val PREFIXES = listOf(RECORD_PREFIX, STOP_PREFIX)

        /** The directory of the records and of the state of the Stop guard, shared by the worktrees of a repository. */
        fun stateDir(commonDir: Path): Path = commonDir.resolve("code-slop")

        /** Deletes the records and the states of the Stop guard in [dir] that nobody changed for [age]. */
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

        /** The session ID [sessionId] reduced to characters that are safe in a file name, or `default`. */
        fun name(sessionId: String?): String =
            sessionId?.replace(Regex("[^A-Za-z0-9_-]"), "_")?.take(MAX_SESSION_LENGTH) ?: "default"

        /** The parts of `[session]` of `code-slop.toml`, each off by default. */
        val SESSION_PARTS = listOf("briefs", "reports", "replies")

        /** The part of `[review] required`, for which the hooks witness the subagents of a review (ADR 016). */
        const val REVIEW_PART = "review"

        private const val MAX_SESSION_LENGTH = 80
        private val MAX_AGE: Duration = Duration.ofDays(30)
    }
}

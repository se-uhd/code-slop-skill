package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.json.Json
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
 * the HEAD of each worktree that the session saw last, and the baseline at the start of the turn (ADR 012). A lock on
 * one file of the state directory orders the hooks of parallel calls.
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
        val baselines: Map<String, BaselineGuard.State> = emptyMap()
    ) {
        /** The commit at HEAD of the worktree [root] at the start of the turn, or HEAD without a record of it. */
        fun start(root: Path): String = baselines[root.toString()]?.commit ?: "HEAD"
    }

    private val file = dir.resolve("session-${name(sessionId)}.json")
    private val lock = dir.resolve("lock")

    fun read(): Record = locked { load() }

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
                    mapOf("commit" to state.commit, "path" to state.path, "text" to state.text)
                }
        )

    private fun load(): Record {
        val values = (runCatching { Json.parse(Files.readString(file)) }.getOrNull() as? Map<*, *>).orEmpty()
        val heads = (values["heads"] as? Map<*, *>).orEmpty().entries
        val baselines = (values["baselines"] as? Map<*, *>).orEmpty().entries
        return Record(
            (values["touched"] as? List<*>).orEmpty().filterIsInstance<String>(),
            heads.mapNotNull { (root, head) -> (head as? String)?.let { root.toString() to it } }.toMap(),
            baselines.mapNotNull { (root, state) -> state(state)?.let { root.toString() to it } }.toMap()
        )
    }

    private fun state(value: Any?): BaselineGuard.State? {
        val fields = (value as? Map<*, *>).orEmpty()
        val path = fields["path"] as? String ?: return null
        return BaselineGuard.State(fields["commit"] as? String, path, fields["text"] as? String)
    }

    private fun <T> locked(action: () -> T): T {
        Files.createDirectories(dir)
        return FileChannel.open(lock, StandardOpenOption.CREATE, StandardOpenOption.WRITE).use { channel ->
            channel.lock().use { action() }
        }
    }

    companion object {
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
                    .filter {
                        it.fileName.toString().let { name ->
                            name.startsWith("session-") ||
                                name.startsWith("stop-")
                        }
                    }.filter {
                        runCatching { Files.getLastModifiedTime(it).toInstant() < oldest }
                            .getOrDefault(false)
                    }.forEach { runCatching { Files.deleteIfExists(it) } }
            }
        }

        /** The session ID [sessionId] reduced to characters that are safe in a file name, or `default`. */
        fun name(sessionId: String?): String =
            sessionId?.replace(Regex("[^A-Za-z0-9_-]"), "_")?.take(MAX_SESSION_LENGTH) ?: "default"

        private const val MAX_SESSION_LENGTH = 80
        private val MAX_AGE: Duration = Duration.ofDays(30)
    }
}

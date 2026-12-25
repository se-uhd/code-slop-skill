package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.json.Json
import de.seuhd.codeslop.cli.util.sha256
import java.nio.file.Files
import java.nio.file.Path

/**
 * The state that the commands keep for the session ID of `--session <id>`, in the file `session-<hash>.json` of the
 * code-slop folder [dir] of the common Git directory. The hash is the SHA-256 of the ID (ADR 017). A lock file
 * serializes parallel calls. A state has no expiry, and a call without its state acts as the first of its session.
 */
class Session(
    private val dir: Path,
    sessionId: String
) {
    /**
     * The hashes of the findings without a line that `check-files` reported ([reported]). The hashes of the findings of
     * the last block of `check-changed-files`, or null after a call that did not block ([blocked]). The paths of the
     * new Markdown files that `check-changed-files` named ([named]).
     */
    data class Record(
        val reported: List<String> = emptyList(),
        val blocked: List<String>? = null,
        val named: List<String> = emptyList()
    )

    private val file = dir.resolve("$PREFIX${sha256(sessionId)}.json")

    /** Changes the record with [change] under the lock, and deletes the file of a record without values. */
    fun update(change: (Record) -> Record) {
        StateFiles.locked<Unit>(dir, LOCK) {
            val changed = change(load())
            if (changed == Record()) {
                Files.deleteIfExists(file)
            } else {
                StateFiles.replace(file, Json.write(json(changed)))
            }
        }
    }

    private fun json(record: Record): Map<String, Any?> =
        mapOf("reported" to record.reported, "blocked" to record.blocked, "named" to record.named)

    private fun load(): Record {
        val values = (runCatching { Json.parse(Files.readString(file)) }.getOrNull() as? Map<*, *>).orEmpty()
        return Record(
            strings(values["reported"]),
            (values["blocked"] as? List<*>)?.filterIsInstance<String>(),
            strings(values["named"])
        )
    }

    private fun strings(value: Any?): List<String> = (value as? List<*>).orEmpty().filterIsInstance<String>()

    companion object {
        /** The name of the code-slop folder in the common Git directory, which [stateDir] returns. */
        const val FOLDER = "code-slop"
        private const val PREFIX = "session-"
        private const val LOCK = "session.lock"

        /** The folder of the states of the commands, which all worktrees of a repository share. */
        fun stateDir(commonDir: Path): Path = commonDir.resolve(FOLDER)
    }
}

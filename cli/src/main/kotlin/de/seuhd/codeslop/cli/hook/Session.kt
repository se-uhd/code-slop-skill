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
     * The hashes of the findings without a line that `check-files` reported ([reported]). One hash for each finding of
     * the last call of `check-changed-files`, if it blocked ([blocked]), and the paths of the new Markdown files that
     * it named ([named]). The state at the start of the session, by the root of each worktree ([start]).
     */
    data class Record(
        val reported: List<String> = emptyList(),
        val blocked: List<String> = emptyList(),
        val named: List<String> = emptyList(),
        val start: Map<String, Start> = emptyMap()
    )

    /**
     * What `record-changed-files` found in a worktree: the [commit] of HEAD, empty without one, and the [files] that
     * differed from it, each with the SHA-256 of its content or null without a regular file. The [contents] are the
     * object IDs of those files that the comparison of the tests can read.
     */
    data class Start(
        val commit: String,
        val files: Map<String, String?>,
        val contents: Map<String, String>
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

    /** The record in the file, or one without values when the file is missing or damaged. */
    fun load(): Record {
        val values = members(runCatching { Json.parse(Files.readString(file)) }.getOrNull())
        return Record(
            strings(values["reported"]),
            strings(values["blocked"]),
            strings(values["named"]),
            members(values["start"]).mapValues { start(members(it.value)) }
        )
    }

    private fun start(values: Map<String, Any?>): Start =
        Start(
            "${values["commit"]}",
            members(values["files"]).mapValues { it.value as? String },
            members(values["contents"]).mapValues { "${it.value}" }
        )

    private fun json(record: Record): Map<String, Any?> =
        mapOf(
            "reported" to record.reported,
            "blocked" to record.blocked,
            "named" to record.named,
            "start" to
                record.start.mapValues { [_, start] ->
                    mapOf("commit" to start.commit, "files" to start.files, "contents" to start.contents)
                }
        )

    private fun members(value: Any?): Map<String, Any?> = (value as? Map<*, *>).orEmpty().mapKeys { "${it.key}" }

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

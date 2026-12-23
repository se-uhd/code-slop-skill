package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.hook.Session
import de.seuhd.codeslop.cli.hook.StateFiles
import de.seuhd.codeslop.cli.json.Json
import de.seuhd.codeslop.cli.util.Git
import de.seuhd.codeslop.cli.util.sha256
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import kotlin.io.path.listDirectoryEntries

/**
 * Stores the review records of a repository in `<git-common-dir>/code-slop/reviews/<id>/`, outside the worktrees, so
 * that `gradle clean`, `git clean`, and the next review keep them. Each folder holds `record.json` and `report.md`, a
 * copy of the report. The local ref `refs/code-slop/reviews/<id>` keeps the reviewed head from `git gc`. A new record
 * appears in one move, and the commands that write records hold the lock `reviews.lock` beside the folder.
 */
class RecordStore(
    private val trees: Trees
) {
    private val dir: Path =
        Session.stateDir(Git.commonDir(trees.root) ?: trees.root.resolve(".git")).resolve(FOLDER)

    /** Runs [action] under the lock of the store, which each command that writes or changes a record takes. */
    fun <T> locked(action: () -> T): T = StateFiles.locked(dir.parent, LOCK, action)

    /** A record as the store reads it. */
    sealed interface Loaded

    /** A record with a content and a report that match the hashes in the record. */
    data class Valid(
        val record: ReviewRecord
    ) : Loaded

    /** A record that the store cannot use, with the reason. */
    data class Invalid(
        val id: String,
        val reason: String
    ) : Loaded

    /** The [Valid] records, and each [Invalid] record with its reason. */
    fun all(): Pair<List<ReviewRecord>, List<Invalid>> {
        val records = mutableListOf<ReviewRecord>()
        val invalid = mutableListOf<Invalid>()
        for (id in ids()) {
            when (val loaded = load(id)) {
                is Valid -> records += loaded.record
                is Invalid -> invalid += loaded
            }
        }
        return records to invalid
    }

    private fun ids(): List<String> =
        if (Files.isDirectory(dir)) dir.listDirectoryEntries().map { it.fileName.toString() }.sorted() else emptyList()

    /** The record [id], named by its ID or by the [short] form of it, or the reason why it cannot be used. */
    fun read(id: String): Loaded = load(ids().singleOrNull { it == id || short(it) == id } ?: id)

    private fun load(id: String): Loaded {
        val folder = dir.resolve(id)
        val text = runCatching { Files.readString(folder.resolve(RECORD)) }.getOrNull()
        val values = text?.let { runCatching { Json.parse(it) }.getOrNull() as? Map<*, *> }
        val record = values?.let(ReviewRecord::of)
        val report = runCatching { Files.readString(folder.resolve(REPORT)) }.getOrNull()
        return when {
            text == null -> Invalid(id, MISSING)
            record == null || record.id != id || values["hash"] != hash(record) -> Invalid(id, CHANGED)
            report == null || sha256(report) != record.report -> Invalid(id, REPORT_CHANGED)
            else -> Valid(record)
        }
    }

    /** A new ID `<base>-<head>` from the base and head trees, with `-2`, `-3`, and so on when the ID is taken. */
    fun newId(
        base: String,
        head: String
    ): String {
        val stem = "$base-$head"
        return generateSequence(1) { it + 1 }.map { if (it == 1) stem else "$stem-$it" }.first {
            !Files.exists(dir.resolve(it))
        }
    }

    /**
     * Removes the folders that an interrupted write left, writes [record] and a copy of [report] into a new folder
     * beside the records, moves it into place, which fails when the record exists, and points the ref of the record at
     * [head]. The caller holds the lock ([locked]), so that no other write runs.
     */
    fun write(
        record: ReviewRecord,
        report: String,
        head: String
    ) {
        val parent = Files.createDirectories(dir).parent
        parent.listDirectoryEntries("$TEMPORARY*").forEach { it.toFile().deleteRecursively() }
        val folder = Files.createTempDirectory(parent, TEMPORARY)
        try {
            Files.writeString(folder.resolve(REPORT), report)
            Files.writeString(folder.resolve(RECORD), json(record))
            Files.move(folder, dir.resolve(record.id), StandardCopyOption.ATOMIC_MOVE)
        } finally {
            folder.toFile().deleteRecursively()
        }
        trees.snapshots.updateRef("$REFS${record.id}", head)
    }

    companion object {
        /**
         * The form of the record [id] in the rows of the commands: the first 12 characters of the base tree and of the
         * head tree, and the number of a further record of the same trees, such as `1047cdd31a35-6a6863545c03-2`.
         */
        fun short(id: String): String =
            ID.matchEntire(id)?.destructured?.let { (base, head, number) ->
                "${base.take(SHORT)}-${head.take(SHORT)}$number"
            } ?: id

        /** The folder for the records in the code-slop state directory, and the prefix of the refs to their heads. */
        const val FOLDER = "reviews"
        const val REFS = "refs/code-slop/reviews/"
        private const val RECORD = "record.json"
        private const val LOCK = "$FOLDER.lock"
        private const val TEMPORARY = "record-"

        // External: https://docs.kernel.org/process/submitting-patches.html a commit ID shortened to its
        // first 12 characters
        private const val SHORT = 12
        private val ID = Regex("""(\p{XDigit}+)-(\p{XDigit}+)(-\d+)?""")
        private const val REPORT = "report.md"
        private const val MISSING = "has no record.json"
        private const val CHANGED = "was changed after code-slop wrote it"
        private const val REPORT_CHANGED =
            "has a report.md that was changed after code-slop write-review-record copied it"
    }
}

private fun json(record: ReviewRecord): String = Json.pretty(record.json() + ("hash" to hash(record))) + "\n"

private fun hash(record: ReviewRecord): String = sha256(Json.write(record.json()))

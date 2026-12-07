package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.hook.Session
import de.seuhd.codeslop.cli.json.Json
import de.seuhd.codeslop.cli.util.Git
import de.seuhd.codeslop.cli.util.GitFacts
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import kotlin.io.path.listDirectoryEntries

/**
 * The review records of a repository in `<git-common-dir>/code-slop/reviews/<id>/`, outside the worktrees, so that
 * `gradle clean`, `git clean`, and the next review keep them. Each folder holds `record.json` and the copy `report.md`
 * of the report, and the local ref `refs/code-slop/reviews/<id>` keeps the head of the review from `git gc`. The
 * common Git directory is the one that [facts] give.
 */
class RecordStore(
    private val trees: Trees,
    private val facts: GitFacts = GitFacts()
) {
    /** The root of the worktree of the store. */
    val root: Path get() = trees.root

    private val dir: Path by lazy {
        Session.stateDir(facts.commonDir(trees.root) ?: trees.root.resolve(".git")).resolve(FOLDER)
    }

    /** A record as the store reads it. */
    sealed interface Loaded

    /** A record whose report and content have the hashes of the record. */
    data class Valid(
        val record: ReviewRecord
    ) : Loaded

    /** A record that the store cannot use, with the reason. */
    data class Invalid(
        val id: String,
        val reason: String
    ) : Loaded

    /** The records whose report and content have the hashes of the record, and the others with the reason. */
    fun all(): Pair<List<ReviewRecord>, List<Invalid>> {
        if (!Files.isDirectory(dir)) return emptyList<ReviewRecord>() to emptyList()
        val ids = dir.listDirectoryEntries().map { it.fileName.toString() }.sorted()
        val records = mutableListOf<ReviewRecord>()
        val invalid = mutableListOf<Invalid>()
        for (id in ids) {
            when (val loaded = read(id)) {
                is Valid -> records += loaded.record
                is Invalid -> invalid += loaded
            }
        }
        return records to invalid
    }

    /**
     * The IDs of the records that the store cannot use: each record that changed after `review-record` wrote it, and
     * each ref of `refs/code-slop/reviews/` without a valid record, such as the ref of a deleted folder.
     */
    fun unreadable(): List<String> {
        val (valid, invalid) = all()
        val refs =
            Git
                .run(trees.root, "for-each-ref", "--format=%(refname)", REFS)
                .orEmpty()
                .lines()
                .filter { it.isNotBlank() }
                .map { it.removePrefix(REFS) }
        return (invalid.map { it.id } + refs.filter { ref -> valid.none { it.id == ref } }).distinct()
    }

    /** The record [id], or the reason why it cannot be used. */
    fun read(id: String): Loaded {
        val folder = dir.resolve(id)
        val text = runCatching { Files.readString(folder.resolve(RECORD)) }.getOrNull()
        val values = text?.let { runCatching { Json.parse(it) }.getOrNull() as? Map<*, *> }
        val record = values?.let(ReviewRecord::of)
        val report = runCatching { Files.readString(folder.resolve(REPORT)) }.getOrNull()
        return when {
            text == null -> Invalid(id, MISSING)
            record == null || record.id != id || values["hash"] != hash(record) -> Invalid(id, CHANGED)
            report == null || Witness.sha256(report) != record.report -> Invalid(id, REPORT_CHANGED)
            else -> Valid(record)
        }
    }

    /** A new ID from the trees of the base and the head, with a number after a second record of the same trees. */
    fun newId(
        base: String,
        head: String
    ): String {
        val stem = "$base-$head"
        return generateSequence(1) { it + 1 }.map { if (it == 1) stem else "$stem-$it" }.first {
            !Files.exists(dir.resolve(it))
        }
    }

    /** Writes [record] with the copy of [report], and the ref of its head. */
    fun write(
        record: ReviewRecord,
        report: String,
        head: String
    ) {
        val folder = Files.createDirectories(dir.resolve(record.id))
        replace(folder.resolve(REPORT), report)
        save(record)
        trees.snapshots.updateRef("$REFS${record.id}", head)
    }

    /** Writes [record] again, such as after `--accepted` or `--fixed`. */
    fun save(record: ReviewRecord) {
        val json = record.json() + ("hash" to hash(record))
        replace(dir.resolve(record.id).resolve(RECORD), Json.pretty(json) + "\n")
    }

    private fun replace(
        file: Path,
        text: String
    ) {
        val temporary = Files.createTempFile(file.parent, "record", ".tmp")
        Files.writeString(temporary, text)
        Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    private fun hash(record: ReviewRecord): String = Witness.sha256(Json.write(record.json()))

    companion object {
        /** The folder of the records in the state directory of code-slop, and the refs of their heads. */
        const val FOLDER = "reviews"
        const val REFS = "refs/code-slop/reviews/"
        private const val RECORD = "record.json"
        private const val REPORT = "report.md"
        private const val MISSING = "has no record.json"
        private const val CHANGED = "was changed after code-slop review-record wrote it"
        private const val REPORT_CHANGED = "has a report.md that was changed after code-slop review-record copied it"
    }
}

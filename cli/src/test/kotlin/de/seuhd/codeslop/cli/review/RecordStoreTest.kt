package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.json.Json
import de.seuhd.codeslop.cli.support.javaProcess
import de.seuhd.codeslop.cli.support.killedWhen
import de.seuhd.codeslop.cli.util.Git
import de.seuhd.codeslop.cli.util.sha256
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.charset.CharacterCodingException
import java.nio.file.FileSystemException
import java.nio.file.Files
import java.nio.file.Path

/** The review record store in the common Git directory, and the hashes that keep a record valid (ADR 009). */
class RecordStoreTest {
    @TempDir
    lateinit var work: Path

    private val reviews by lazy { Reviews(work) }

    @Test
    fun `names a record by the trees of its base and its head, and numbers each further record of the same trees`() {
        val base = reviews.head()
        val head = reviews.commit("src/app.sh", "echo two\n")

        val ids = (1..3).map { reviews.record(base, head).id }

        val stem = "${reviews.tree(base)}-${reviews.tree(head)}"
        assertThat(ids).containsExactly(stem, "$stem-2", "$stem-3")
    }

    @Test
    fun `refuses to write a record over the folder of a record with the same ID, and keeps that record`() {
        val head = reviews.commit("src/app.sh", "echo two\n")
        val id = checkNotNull(reviews.record("$head^", head).id)
        val store = RecordStore(Trees(reviews.root))
        val record = (store.read(id) as RecordStore.Valid).record

        assertThatThrownBy { store.write(record.copy(kind = ReviewRecord.SHORT), "# Other\n", head) }
            .isInstanceOf(FileSystemException::class.java)
        assertThat((store.read(id) as RecordStore.Valid).record).isEqualTo(record)
    }

    @Test
    fun `leaves no folder in the store after a write that fails, so that the store holds no invalid record`() {
        val base = reviews.head()
        val head = reviews.commit("src/app.sh", "echo two\n")
        val full = reviews.record(base, head, report = reviews.report("full", "I1 major src/app.sh:1 open"))
        val fix = reviews.commit("src/app.sh", "echo fixed\n")
        val store = RecordStore(Trees(reviews.root))
        val record = (store.read(checkNotNull(full.id)) as RecordStore.Valid).record

        assertThatThrownBy { store.write(record.copy(id = "$head-$fix"), UNENCODABLE, fix) }
            .isInstanceOf(CharacterCodingException::class.java)
        val closed = reviews.report("pass", "I1 major src/app.sh:1 closed")
        val pass = reviews.record(head, fix, ReviewRecord.FOLLOW_UP, closed, full.id)

        assertThat(store.all().second).isEmpty()
        assertThat(pass.result.issues).isEmpty()
        assertThat(pass.id).isEqualTo("${reviews.tree(base)}-${reviews.tree(fix)}")
    }

    @Test
    fun `removes at the next write the temporary folder of a write that a kill ended before its move`() {
        val base = reviews.head()
        val head = reviews.commit("src/app.sh", "echo two\n")
        val report = Path.of(reviews.planned(reviews.report("large"), base, head))
        val end = "\n## 3. Issues\n"
        Files.writeString(report, Files.readString(report).replace(end, "\n${PADDING.repeat(LARGE)}$end"))
        val state = checkNotNull(Git.commonDir(reviews.root)).resolve("code-slop")
        val command = listOf(MAIN, "write-review-record", "--root", "${reviews.root}", "--report", "$report")
        val write = javaProcess(command + listOf("--base", base, "--head", head, "--type", "full"))
        val temporary = { name: String -> name.startsWith("record-") }
        val left = (1..ATTEMPTS).firstNotNullOfOrNull { write.killedWhen(state, TIMEOUT, temporary).ifEmpty { null } }

        val next = reviews.record(base, head)

        val names = Files.list(state).use { files -> files.map { "${it.fileName}" }.toList() }
        val [records, invalid] = RecordStore(Trees(reviews.root)).all()
        assertThat(left).hasSize(1)
        assertThat(records.map { it.id }).endsWith(next.id)
        assertThat(invalid).isEmpty()
        assertThat(names).noneMatch(temporary)
    }

    @Test
    fun `leaves out a record whose findings were edited in its record json`() {
        val head = reviews.commit("src/app.sh", "echo two\n")
        val report = reviews.report("full", "I1 major src/app.sh:1 open")
        val id = checkNotNull(reviews.record("$head^", head, report = report).id)
        val file = Git.commonDir(reviews.root)!!.resolve("code-slop/reviews/$id/record.json")
        val text = Files.readString(file)

        Files.writeString(file, text.replace("\"state\": \"open\"", "\"state\": \"closed\""))
        val store = RecordStore(Trees(reviews.root))

        assertThat(text).contains("\"state\": \"open\"")
        assertThat(store.read(id)).isInstanceOf(RecordStore.Invalid::class.java)
        assertThat(store.all().first).isEmpty()
    }

    @Test
    fun `reads back the places of a finding whose Files line has code in a code span`() {
        val head = reviews.commit("src/app.sh", "echo two\n")
        val report = Path.of(reviews.report("full", "I1 major src/app.sh:1 open"))
        Files.writeString(report, Files.readString(report).replace("`src/app.sh:1`", "`src/app.sh:1`, `$CODE`"))
        val written = ReportIssues.ofReport(Files.readString(report)).issues.single()
        val id = checkNotNull(reviews.record("$head^", head, report = report.toString()).id)

        val loaded = RecordStore(Trees(reviews.root)).read(id)

        assertThat(written.places).containsExactlyElementsOf(PLACES)
        assertThat(places(loaded)).isEqualTo(written.places)
    }

    @Test
    fun `writes a record with the fields that its hash covers, and the hash last`() {
        val head = reviews.commit("src/app.sh", "echo two\n")
        val report = reviews.report("full", "I1 major src/app.sh:1 open")
        val id = checkNotNull(reviews.record("$head^", head, report = report).id)
        val file = Git.commonDir(reviews.root)!!.resolve("code-slop/reviews/$id/record.json")

        val written = Json.parse(Files.readString(file)) as Map<*, *>
        val loaded = RecordStore(Trees(reviews.root)).read(id)

        assertThat(written.keys.toList()).containsExactly(
            "id",
            "kind",
            "previous",
            "time",
            "base",
            "head",
            "worktree",
            "untracked",
            "issues",
            "report",
            "hash"
        )
        assertThat((loaded as RecordStore.Valid).record.issues.map { it.id }).containsExactly("I1")
    }

    @Test
    fun `leaves out a record with a key that no release writes now, also one of an earlier release with its hash`() {
        val head = reviews.commit("src/app.sh", "echo two\n")
        val id = checkNotNull(reviews.record("$head^", head).id)
        val file = Git.commonDir(reviews.root)!!.resolve("code-slop/reviews/$id/record.json")
        val written = (Json.parse(Files.readString(file)) as Map<*, *>) - "hash"
        val stored = mapOf("witnessed" to true, "cost" to mapOf("subagents" to 1L, "minutes" to 12L, "tokens" to 1200L))
        val earlier =
            EARLIER_ORDER.associateWith { key -> stored[key] ?: written[if (key == "findings") "issues" else key] }
        val store = RecordStore(Trees(reviews.root))
        val invalid = { members: Map<*, *> ->
            Files.writeString(file, Json.pretty(members + ("hash" to sha256(Json.write(members)))) + "\n")
            store.all().second.map { it.id }
        }

        assertThat(invalid(written)).isEmpty()
        assertThat(invalid(written + ("witnessed" to true))).containsExactly(id)
        assertThat(invalid(earlier)).containsExactly(id)
        assertThat(store.read(id)).isInstanceOf(RecordStore.Invalid::class.java)
    }

    @Test
    fun `reads each stored place back as the text that it was stored as`() {
        val stored = listOf("src/app.sh:3-5", "src/app.sh:7", "Makefile", "loads", "43-44", "", "a:1:2-3", "a.kt:007")

        val places = stored.map(Place::stored)

        assertThat(places.map { it.toString() }).isEqualTo(stored)
        assertThat(places.take(2)).containsExactly(Place("src/app.sh", 3, 5), Place("src/app.sh", 7))
    }

    private fun places(loaded: RecordStore.Loaded): List<Place> {
        val record = (loaded as RecordStore.Valid).record
        return record.issues.single().places
    }

    private companion object {
        const val CODE = "loads(it, file.path)"
        const val UNENCODABLE = "\uD800"
        const val MAIN = "de.seuhd.codeslop.cli.MainKt"
        const val PADDING = "The scope holds this line once more, so that the write of the report takes time.\n"
        const val LARGE = 200_000
        const val ATTEMPTS = 5
        const val TIMEOUT = 60L
        val PLACES = listOf(Place("src/app.sh", 1), Place("loads"), Place("it"), Place("file.path"))

        // ADR-025 the keys of a record of the release 2026-12_rev5 in its order, whose hash that release accepts
        val EARLIER_ORDER =
            listOf("id", "kind", "previous", "time", "nodes", "worktree", "untracked", "findings", "witnessed", "cost")
                .plus(listOf("lines", "report"))
    }
}

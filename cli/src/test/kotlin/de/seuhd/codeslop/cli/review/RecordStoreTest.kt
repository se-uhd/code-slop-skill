package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.util.Git
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

/** The review record store in the common Git directory, and the hashes that keep a record valid (ADR 016). */
class RecordStoreTest {
    @TempDir
    lateinit var work: Path

    private val reviews by lazy { Reviews(work) }

    @Test
    fun `names a record by the trees of its base and its head, and numbers each further record of the same trees`() {
        val base = reviews.head()
        val head = reviews.commit("src/app.sh", "echo two\n")

        val ids = RUNS.map { reviews.record(base, head, run = it).id }

        val stem = "${reviews.tree(base)}-${reviews.tree(head)}"
        assertThat(ids).containsExactly(stem, "$stem-2", "$stem-3")
    }

    @Test
    fun `leaves out a record whose findings were edited in its record json`() {
        val head = reviews.commit("src/app.sh", "echo two\n")
        val report = reviews.report("full", "F1 major src/app.sh:1 open")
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
        val report = Path.of(reviews.report("full", "F1 major src/app.sh:1 open"))
        Files.writeString(report, Files.readString(report).replace("`src/app.sh:1`", "`src/app.sh:1`, `$CODE`"))
        val written = ReportFindings.ofReport(Files.readString(report)).findings.single()
        val id = checkNotNull(reviews.record("$head^", head, report = report.toString()).id)

        val loaded = RecordStore(Trees(reviews.root)).read(id)

        assertThat(written.places).containsExactlyElementsOf(PLACES)
        assertThat(places(loaded)).isEqualTo(written.places)
    }

    @Test
    fun `reads a record that the release 2026-12_rev4 wrote for a finding with code in a code span`() {
        val fixture = Path.of(checkNotNull(javaClass.getResource("/review/record-2026-12_rev4/record.json")).toURI())
        val folder = Files.createDirectories(Git.commonDir(reviews.root)!!.resolve("code-slop/reviews/$REV4"))
        Files.copy(fixture, folder.resolve("record.json"))
        Files.copy(fixture.resolveSibling("report.md.txt"), folder.resolve("report.md"))

        val loaded = RecordStore(Trees(reviews.root)).read(REV4)

        assertThat(places(loaded)).containsExactlyElementsOf(PLACES)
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
        return record.findings.single().places
    }

    private companion object {
        val RUNS = listOf("20261205T100000Z", "20261205T110000Z", "20261205T120000Z")
        const val CODE = "loads(it, file.path)"
        const val REV4 = "f42c3cc16f0233dd8961127fdee03ddbf539dfd0-d08319bc300d17e320f5e60b02aed891fdda0eed"
        val PLACES = listOf(Place("src/app.sh", 1), Place("loads"), Place("it"), Place("file.path"))
    }
}

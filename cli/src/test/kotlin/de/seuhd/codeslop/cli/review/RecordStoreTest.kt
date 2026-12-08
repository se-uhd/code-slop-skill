package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.util.Git
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

/** The store of the review records in the common Git directory, and the hashes that keep a record valid (ADR 016). */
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

    private companion object {
        val RUNS = listOf("20261205T100000Z", "20261205T110000Z", "20261205T120000Z")
    }
}

package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.support.OutputRows
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/**
 * The record that `write-review-record` writes: its base and head, the status of each finding after a review with
 * `--previous`, and the plan before the review (ADR 027).
 */
class RecordWriterTest {
    @TempDir
    lateinit var work: Path

    private val reviews by lazy { Reviews(work) }
    private val store by lazy { RecordStore(Trees(reviews.root)) }

    private fun stored(id: String?): ReviewRecord = (store.read(checkNotNull(id)) as RecordStore.Valid).record

    @Test
    fun `records the base and the head of a review, and the base of the previous record with --previous`() {
        val base = reviews.head()
        val head = reviews.commit("src/app.sh", "echo two\n")
        val full = reviews.record(base, head, report = reviews.report("full", "I1 major src/app.sh:1 open"))
        val fix = reviews.commit("src/app.sh", "echo fixed\n")
        val closed = reviews.report("pass", "I1 major src/app.sh:1 closed", "I2 minor src/app.sh:1 open")

        val pass = stored(reviews.record(head, fix, ReviewRecord.FOLLOW_UP, closed, full.id).id)

        assertThat(stored(full.id).base).isEqualTo(Node(base, reviews.tree(base)))
        assertThat(pass.base).isEqualTo(Node(base, reviews.tree(base)))
        assertThat(pass.head).isEqualTo(Node(fix, reviews.tree(fix)))
        assertThat(pass.id).startsWith(reviews.tree(base))
        assertThat(pass.previous).isEqualTo(full.id)
        assertThat(pass.issues.map { "${it.id} ${it.state}" }).containsExactly("I1 closed", "I2 open")
    }

    @Test
    fun `plans a short review below short-lines changed lines and a full one from there, whatever came before`() {
        val base = reviews.head()
        val first = reviews.commit("src/app.sh", (1..90).joinToString("") { "echo $it\n" })
        val second = reviews.commit("src/lib.sh", (1..9).joinToString("") { "echo $it\n" })
        reviews.record(base, first, ReviewRecord.SHORT)
        val third = reviews.commit("src/other.sh", (1..100).joinToString("") { "echo $it\n" })

        val short = Recorder(reviews.root).plan(first, second)
        val full = Recorder(reviews.root).plan(second, third)

        assertThat(short.lines).contains("lines: 9", "type: short")
        assertThat(full.lines).contains("lines: 100", "type: full")
    }

    @Test
    fun `plans no line and no reviewer for a binary file`() {
        val base = reviews.head()
        reviews.repository.write("src/lib.so", "\u0000" + "row\n".repeat(50))
        val head = reviews.commit("tests/app.bats", "@test \"app\" {\n  true\n}\n")

        val plan = Recorder(reviews.root).plan(base, head)

        assertThat(plan.lines).contains("lines: 3")
        assertThat(categories(plan.lines))
            .containsExactly("functional-correctness", "robustness", "root-cause", "tests")
    }

    @Test
    fun `plans the reviewer of documents for a range of only test data, which it reads for prompt injection`() {
        val base = reviews.head()
        val head = reviews.commit("tests/fixtures/orders.json", "{\"total\": 3}\n")

        val plan = Recorder(reviews.root).plan(base, head)

        assertThat(categories(plan.lines)).containsExactly(
            "functional-correctness",
            "robustness",
            "maintainability",
            "architecture",
            "documentation",
            "root-cause",
            "tests"
        )
    }

    @Test
    fun `does not plan a review from a base or to a head that is no commit`() {
        val head = reviews.commit("src/app.sh", "echo two\n")
        val recorder = Recorder(reviews.root)

        val base = recorder.plan("0123456", head)
        val target = recorder.plan("$head^", "0123456")

        assertThat(listOf(base, target)).allSatisfy { assertThat(it.lines).isEmpty() }
        assertThat(OutputRows.kinds((base.result.failures + target.result.failures).joinToString("\n")))
            .containsExactly("unknown-commit", "unknown-commit")
        assertThat(base.result.failures.single()).contains("--base")
        assertThat(target.result.failures.single()).contains("--head")
    }

    @Test
    fun `refuses a follow-up whose report does not give the status of a finding of the previous record`() {
        val base = reviews.head()
        val head = reviews.commit("src/app.sh", "echo two\n")
        val full = reviews.record(base, head, report = reviews.report("full", "I1 major src/app.sh:1 open"))
        val fix = reviews.commit("src/app.sh", "echo fixed\n")

        val pass = reviews.record(head, fix, ReviewRecord.FOLLOW_UP, reviews.report("silent"), full.id)

        assertThat(pass.id).isNull()
        assertThat(pass.result.issues.map { it.kind }).contains("issue-without-status")
        assertThat(pass.result.issues.map { it.message }).anyMatch { "I1" in it && checkNotNull(full.id) in it }
    }
}

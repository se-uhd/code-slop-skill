package de.seuhd.codeslop.cli.review

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/**
 * The record that `review-record` writes: the node of each finding, the states of a verification pass, the witness
 * of a short review and its minutes, and the plan before the review (ADR 016).
 */
class RecordWriterTest {
    @TempDir
    lateinit var work: Path

    private val reviews by lazy { Reviews(work) }
    private val store by lazy { RecordStore(Trees(reviews.root)) }
    private val session = mapOf(WitnessCheck.CLAUDE_SESSION to "s-1")

    private fun stored(id: String?): ReviewRecord = (store.read(checkNotNull(id)) as RecordStore.Valid).record

    @Test
    fun `gives a finding the first node from which all of its lines exist, and the working tree for a new line`() {
        val base = reviews.commit("src/lib.sh", "echo a\necho b\n")
        reviews.commit("src/lib.sh", "echo A\necho b\n")
        reviews.commit("src/new.sh", "echo new\n")
        reviews.repository.write("src/new.sh", "echo new\necho newer\n")
        val report =
            reviews.report(
                "nodes",
                "F1 major src/lib.sh:1-2 open",
                "F2 minor src/lib.sh:1 open",
                "F3 minor src/new.sh:2 open",
                "F4 minor src/app.sh:1 open"
            )

        val outcome = reviews.record(base, ReviewRange.WORKTREE, report = report)

        assertThat(stored(outcome.id).findings.map { "${it.id} ${it.node}" })
            .containsExactly("F1 0", "F2 1", "F3 3", "F4 0")
    }

    @Test
    fun `gives a finding the base when one of its places has no line or no blame, whatever its other places`() {
        val base = reviews.commit("README.md", "# App\n")
        reviews.commit("src/lib.sh", "echo lib\n")
        val head = reviews.commit("src/app.sh", "echo one\necho two\necho three\n")
        val report =
            reviews.report(
                "places",
                "F1 major README.md,src/app.sh:3 open",
                "F2 minor src/gone.sh:1,src/app.sh:3 open",
                "F3 minor src/app.sh:3 open"
            )

        val outcome = reviews.record(base, head, report = report)

        assertThat(stored(outcome.id).findings.map { "${it.id} ${it.node}" }).containsExactly("F1 0", "F2 0", "F3 2")
    }

    @Test
    fun `refuses a short review whose reviewer leaves out an area of the changed files`() {
        val base = reviews.head()
        val head = reviews.commit("src/app.sh", "echo two\n")
        val run = reviews.run(base, head)
        reviews.witness(
            "s-1",
            reviews.subagent("r1", mapOf(Briefs.REVIEWER to "robustness (Robustness)"), run),
            reviews.subagent("d1", mapOf(Briefs.DISPROVER to ""), run)
        )

        val outcome = reviews.record(base, head, ReviewRecord.SHORT, reviews.report("none"), env = session)

        assertThat(outcome.id).isNull()
        assertThat(outcome.result.violations.map { it.message })
            .singleElement()
            .matches { "architecture" in it }
    }

    @Test
    fun `counts the minutes of the subagents from the first start to the last end, up to a whole minute`() {
        val base = reviews.head()
        val head = reviews.commit("src/app.sh", "echo two\n")
        val roles = mapOf(Briefs.REVIEWER to Reviews.ALL_AREAS, Briefs.DISPROVER to "")
        val reviewer = reviews.subagent("r1", roles, reviews.run(base, head)).copy(end = "2026-12-05T10:12:00Z")
        reviews.witness("s-1", reviewer)

        val outcome = reviews.record(base, head, ReviewRecord.SHORT, reviews.report("none"), env = session)

        assertThat(stored(outcome.id).cost.minutes).isEqualTo(12L)
    }

    @Test
    fun `plans a full review once the changed lines and the chain of short reviews reach short-lines`() {
        val base = reviews.head()
        val first = reviews.commit("src/app.sh", (1..20).joinToString("") { "echo $it\n" })
        val second = reviews.commit("src/lib.sh", (1..9).joinToString("") { "echo $it\n" })
        reviews.record(base, first, ReviewRecord.SHORT)

        val plan = Recorder(reviews.root).plan(first, second)

        assertThat(plan.lines).contains("lines: 9", "chain: 21", "kind: full")
    }

    @Test
    fun `does not plan a review from a base or to a head that is no commit`() {
        val head = reviews.commit("src/app.sh", "echo two\n")
        val recorder = Recorder(reviews.root)

        val base = recorder.plan("0123456", head)
        val target = recorder.plan("$head^", "0123456")

        assertThat(listOf(base, target)).allSatisfy { assertThat(it.lines).isEmpty() }
        assertThat(base.result.failures.single()).contains("--base")
        assertThat(target.result.failures.single()).contains("--head")
    }

    @Test
    fun `refuses a verification pass whose report does not give a state of a finding of the previous record`() {
        val base = reviews.head()
        val head = reviews.commit("src/app.sh", "echo two\n")
        val full = reviews.record(base, head, report = reviews.report("full", "F1 major src/app.sh:1 open"))
        val fix = reviews.commit("src/app.sh", "echo fixed\n")

        val pass = reviews.record(head, fix, ReviewRecord.VERIFY, reviews.report("silent"), full.id)

        assertThat(pass.id).isNull()
        assertThat(pass.result.violations.map { it.message }).anyMatch { "F1" in it && checkNotNull(full.id) in it }
    }
}

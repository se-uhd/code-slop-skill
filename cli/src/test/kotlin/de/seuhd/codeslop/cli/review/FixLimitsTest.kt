package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.config.Config
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/**
 * The limits for short reviews and verification passes over the chain of records since the last full review, with the
 * defaults `short-lines = 30` and `verify-lines = 200` (ADR 016). The records hold trees such as `t1`.
 */
class FixLimitsTest {
    @TempDir
    lateinit var work: Path

    private val reviews by lazy { Reviews(work) }
    private val trees by lazy { Trees(reviews.root) }
    private val limits by lazy { FixLimits(trees, RecordStore(trees), ReviewConfig(Config.EMPTY)) }

    private fun record(
        kind: String,
        base: String,
        head: String,
        lines: Int,
        findings: List<RecordFinding> = emptyList()
    ) = ReviewRecord(
        id = "$base-$head",
        kind = kind,
        previous = null,
        run = null,
        time = "",
        nodes = listOf(Node(null, base), Node(null, head)),
        worktree = false,
        untracked = emptyMap(),
        findings = findings,
        witnessed = false,
        client = null,
        session = null,
        subagents = emptyList(),
        cost = Cost.UNKNOWN,
        lines = lines,
        report = ""
    )

    @Test
    fun `counts the lines of the path with the most lines since the last full review`() {
        val full = record(ReviewRecord.FULL, "t0", "t1", 100)
        val first = record(ReviewRecord.SHORT, "t1", "t2", 5)
        val direct = record(ReviewRecord.SHORT, "t1", "t3", 10)
        val chained = record(ReviewRecord.SHORT, "t2", "t3", 7)

        val orders = listOf(listOf(full, first, direct, chained), listOf(chained, direct, first, full))

        assertThat(orders.map { limits.since("t3", it) }).containsExactly(12, 12)
    }

    @Test
    fun `keeps a short review within short-lines only below the limit over its chain`() {
        val full = record(ReviewRecord.FULL, "t0", "t1", 100)
        val below = record(ReviewRecord.SHORT, "t1", "t2", 29)
        val at = record(ReviewRecord.SHORT, "t1", "t2", 30)
        val after = record(ReviewRecord.SHORT, "t2", "t3", 1)

        assertThat(limits.withinShort(below, listOf(full, below))).isTrue()
        assertThat(limits.withinShort(at, listOf(full, at))).isFalse()
        assertThat(limits.withinShort(after, listOf(full, below, after))).isFalse()
    }

    @Test
    fun `refuses a short review from short-lines changed lines on`() {
        assertThat(limits.short("t0", 29)).isEmpty()
        assertThat(limits.short("t0", 30).single().path).isEqualTo("--kind")
    }

    @Test
    fun `refuses the fixes of a verification pass above verify-lines, and passes verify-lines itself`() {
        val finding = RecordFinding("F1", "A defect", "major", Place.parse("`src/app.sh:1`"), "open", 1, "t0-t1")
        val previous = record(ReviewRecord.FULL, "t0", "t1", 10, listOf(finding))
        val fix = { lines: Int ->
            FixLimits(trees, RecordStore(trees), ReviewConfig(Config.EMPTY)) { _, _ -> mapOf("src/app.sh" to lines) }
        }

        assertThat(fix(200).verify(previous, "t2")).isEmpty()
        assertThat(fix(201).verify(previous, "t2").single().path).isEqualTo("--kind")
    }

    @Test
    fun `refuses a verification pass that changes a file that no open finding names`() {
        val base = reviews.head()
        val head = reviews.commit("src/app.sh", "echo two\n")
        val full = reviews.record(base, head, report = reviews.report("full", "F1 major src/app.sh:1 open"))
        val fix = reviews.commit("src/lib.sh", "echo lib\n")
        val previous = (RecordStore(trees).read(checkNotNull(full.id)) as RecordStore.Valid).record

        val violations = limits.verify(previous, reviews.tree(fix))

        assertThat(violations.single().message).contains("src/lib.sh")
    }
}

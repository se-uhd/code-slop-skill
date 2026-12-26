package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.support.HANG_SECONDS
import de.seuhd.codeslop.cli.support.OutputRows
import de.seuhd.codeslop.cli.support.withProcessStarts
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/**
 * The Git processes of `check-push` on pushes and ranges of many generated commits (ADR 027). Each
 * test bounds the number of processes that a check starts to 30, which the load of the machine cannot change. A test
 * fails when the check runs Git once per commit or once per record.
 */
@Timeout(value = HANG_SECONDS, unit = TimeUnit.SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class PushCheckTimeTest {
    @TempDir
    lateinit var work: Path

    private val reviews by lazy { Reviews(work) }
    private val git get() = reviews.repository

    private fun places(rows: List<String>): List<Pair<String?, String>> =
        OutputRows.placesAndKinds(rows.joinToString("\n"))

    private fun push(
        local: String,
        remote: String,
        url: Path
    ): Pair<CheckResult, List<String>> =
        withProcessStarts {
            PushCheck(reviews.root).check(listOf(PushCheck.Update(REF, local, REF, remote)), url.toString())
        }

    private fun appended(count: Int): String = "echo one\n" + (1..count).joinToString("") { "echo $it\n" }

    @Test
    fun `refuses a push of many commits without a review and passes it with one`() {
        val url = reviews.remote()
        val base = reviews.head()
        git.git("push", "-q", "origin", "main")
        val commits = reviews.commits("src/app.sh", (1..MANY).map(::appended))

        val [refused, refusedProcesses] = push(commits.last(), base, url)
        val record = reviews.record(base, commits.last())
        val [passed, passedProcesses] = push(commits.last(), base, url)

        assertThat(refused.issues.map { it.path to it.kind }).containsExactly(REF to "commit-without-review-record")
        assertThat(refused.issues.single().message).contains("$base..${commits.last()}")
        assertThat(record.id).isEqualTo("${reviews.tree(base)}-${reviews.tree(commits.last())}")
        assertThat(passed.exitCode).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(places(passed.notes)).containsExactly(REF to "reviewed-push")
        assertThat(listOf(refusedProcesses, passedProcesses)).allSatisfy {
            assertThat(it).hasSizeLessThanOrEqualTo(GIT_PROCESSES)
        }
    }

    @Test
    fun `passes many commits with the full review that closes the finding of an earlier record, also as a range`() {
        val url = reviews.remote()
        val base = reviews.head()
        git.git("push", "-q", "origin", "main")
        val commits = reviews.commits("src/app.sh", (1..MANY).map(::appended))
        val defect = commits[MANY - 2]
        val full = reviews.record(base, defect, report = reviews.report("full", "I1 major src/app.sh:1 open"))
        val closed = reviews.report("closed", "I1 major src/app.sh:1 closed")
        val next = reviews.record(defect, commits.last(), ReviewRecord.FULL, closed, full.id)
        val range = "$base..${commits.last()}"

        val [checked, rangeProcesses] = withProcessStarts { PushCheck(reviews.root).range(range) }
        val [pushed, pushedProcesses] = push(commits.last(), base, url)

        assertThat(listOf(checked, pushed).map { it.exitCode }).containsOnly(CheckResult.EXIT_CLEAN)
        assertThat(places(checked.notes)).containsExactly(range to "reviewed-push")
        assertThat(checked.notes.single()).contains(RecordStore.short(checkNotNull(next.id)), "(full)")
        assertThat(places(pushed.notes)).containsExactly(REF to "reviewed-push")
        assertThat(listOf(rangeProcesses, pushedProcesses)).allSatisfy {
            assertThat(it).hasSizeLessThanOrEqualTo(GIT_PROCESSES)
        }
    }

    @Test
    fun `refuses an unreviewed commit after many reviewed commits, beside the records of many other ranges`() {
        val url = reviews.remote()
        val base = reviews.head()
        git.git("push", "-q", "origin", "main")
        val commits = reviews.commits("src/app.sh", (1..MANY).map(::appended))
        commits.takeLast(RECORDS).forEach { reviews.record(base, it) }
        val unreviewed = reviews.commit("src/other.sh", "echo other\n")

        val [result, processes] = push(unreviewed, base, url)

        assertThat(result.issues.map { it.path to it.kind }).containsExactly(REF to "commit-without-review-record")
        assertThat(result.issues.single().message).contains("$base..$unreviewed")
        assertThat(processes).hasSizeLessThanOrEqualTo(GIT_PROCESSES)
    }

    private companion object {
        const val GIT_PROCESSES = 30
        const val MANY = 300
        const val RECORDS = 20
        const val REF = "refs/heads/main"
    }
}

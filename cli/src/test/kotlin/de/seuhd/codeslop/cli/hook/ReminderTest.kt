package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.json.Json
import de.seuhd.codeslop.cli.review.Briefs
import de.seuhd.codeslop.cli.review.RecordStore
import de.seuhd.codeslop.cli.review.ReviewRecord
import de.seuhd.codeslop.cli.review.Reviews
import de.seuhd.codeslop.cli.review.Trees
import de.seuhd.codeslop.cli.review.WitnessCheck
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Path
import java.time.Duration
import java.time.Instant

/**
 * The note at the end of a turn that the branch waits for a review and a push (ADR 016), with the Stop events of Claude
 * Code and Codex. It goes only into `systemMessage`, also beside a block of the Stop guard.
 */
class ReminderTest {
    @TempDir
    lateinit var work: Path

    private val reviews by lazy {
        Reviews(work).apply {
            remote()
            repository.git("push", "-q", "-u", "origin", "main")
        }
    }

    private fun commits(count: Int) = repeat(count) { reviews.commit("src/app.sh", "echo $it\n") }

    private fun stop(
        client: String,
        active: Boolean = false
    ): Map<*, *> {
        val output = Dispatcher(reviews.root).handle(Events.parse(client, "stop", reviews.root, active = active)).stdout
        return if (output.isEmpty()) emptyMap<String, Any>() else Json.parse(output) as Map<*, *>
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex"])
    fun `notes the unpushed commits once per session with the range and the command of the review`(client: String) {
        commits(5)

        val first = stop(client)
        val again = stop(client)

        assertThat(first.keys).containsExactly("systemMessage")
        assertThat(first["systemMessage"].toString()).contains("5 commits", "..HEAD", "adversarial-review-diff")
        assertThat(again).isEmpty()
    }

    @Test
    fun `notes again for another session and when the count of unpushed commits doubles`() {
        commits(5)
        stop("claude")

        val other = stop("codex")
        commits(4)
        val below = stop("claude")
        commits(1)
        val doubled = stop("claude")

        assertThat(other["systemMessage"].toString()).contains("5 commits")
        assertThat(below).isEmpty()
        assertThat(doubled["systemMessage"].toString()).contains("10 commits")
    }

    @Test
    fun `stays silent below the limits and where neither the turn nor the upstream commit requires records`() {
        commits(4)

        val below = stop("claude")
        reviews.repository.write("code-slop.toml", "[review]\nrequired = false\n")
        reviews.repository.commit("chore: stop the reviews\n\n- Stop the reviews")
        reviews.repository.git("push", "-q", "origin", "main")
        commits(5)
        val off = stop("codex")

        assertThat(below).isEmpty()
        assertThat(off["systemMessage"].toString()).doesNotContain("not pushed")
    }

    @Test
    fun `notes the unpushed commits where the upstream commit requires records and HEAD turns them off`() {
        reviews.repository.write("code-slop.toml", "[review]\nrequired = false\n")
        reviews.repository.commit("chore: pause reviews\n\n- Pause the reviews")
        commits(4)

        val note = stop("claude")

        assertThat(note["systemMessage"].toString()).contains("5 commits", "adversarial-review-diff")
    }

    @Test
    fun `names the failure of the check instead of the coverage, for an upstream commit with a wrong key`() {
        reviews.repository.write("code-slop.toml", "[review]\nrequired = true\nshort-lines = \"thirty\"\n")
        reviews.repository.commit("chore: set short lines\n\n- Set the short lines")
        reviews.repository.git("push", "-q", "origin", "main")
        reviews.repository.write("code-slop.toml", "[review]\nrequired = true\nshort-lines = 30\n")
        reviews.repository.commit("fix: correct short lines\n\n- Correct the short lines")
        commits(4)

        val note = stop("claude")["systemMessage"].toString()

        assertThat(note).contains("5 commits", "short-lines").doesNotContain("cover them")
    }

    @Test
    fun `names the commit of a fix that the branch lacks instead of the coverage`() {
        val base = reviews.head()
        commits(4)
        val head = reviews.commit("src/app.sh", "echo defect\n")
        val full = reviews.record(base, head, report = reviews.report("full", "F1 major src/app.sh:1 open"))
        reviews.repository.git("checkout", "-q", "-b", "fix")
        val fix = reviews.commit("src/app.sh", "echo fixed\n")
        reviews.record(head, fix, ReviewRecord.VERIFY, reviews.report("pass", "F1 major src/app.sh:1 closed"), full.id)
        reviews.repository.git("checkout", "-q", "main")

        val note = stop("claude")["systemMessage"].toString()

        assertThat(note).contains("5 commits", "F1", fix.take(12)).doesNotContain("cover them")
    }

    @Test
    fun `notes an old unpushed commit and again 24 hours after the last note`() {
        commits(1)
        val config = Config.committed(reviews.root)
        val later = Instant.now().plus(Duration.ofHours(HOURS))

        val old = Reminder(reviews.root) { later }.note(config, "s-1")
        val same = Reminder(reviews.root) { later }.note(config, "s-1")
        val nextDay = Reminder(reviews.root) { later.plus(Duration.ofHours(HOURS)) }.note(config, "s-1")

        assertThat(old).contains("1 commit that", "$HOURS hours")
        assertThat(same).isNull()
        assertThat(nextDay).isNotNull()
    }

    @Test
    fun `names the verification pass and the cost of the last review`() {
        val base = reviews.head()
        commits(5)
        val head = reviews.head()
        val id =
            checkNotNull(reviews.record(base, head, report = reviews.report("full", "F1 major src/app.sh:1 open")).id)
        val cost = (RecordStore(Trees(reviews.root)).read(id) as RecordStore.Valid).record.cost

        val note = stop("claude")["systemMessage"].toString()

        assertThat(note).contains("--previous $id", cost.toString())
    }

    @Test
    fun `keeps the note beside a block of the Stop guard`() {
        commits(5)
        val sleepy = "src/test/kotlin/SleepyTest.kt"
        reviews.repository.write(
            sleepy,
            "import org.junit.jupiter.api.Test\n\nclass SleepyTest {\n    @Test\n    fun x() {\n" +
                "        Thread.sleep(10)\n    }\n}\n"
        )
        Dispatcher(reviews.root).handle(Events.edit("claude", reviews.root, sleepy))

        val blocked = stop("claude")

        assertThat(blocked["decision"]).isEqualTo("block")
        assertThat(blocked["reason"].toString()).doesNotContain("unpushed", "not pushed")
        assertThat(blocked["systemMessage"].toString()).contains("not pushed")
    }

    @Test
    fun `notes the commits of a branch without an upstream that no remote has, from the commit before them`() {
        val base = reviews.head()
        reviews.repository.git("checkout", "-q", "-b", "topic")
        commits(5)

        val note = stop("claude")["systemMessage"].toString()

        assertThat(note).contains("topic", "5 commits", "${base.take(12)}..HEAD")
    }

    @Test
    fun `counts the commits that the upstream commit lacks, also where another remote ref has them`() {
        commits(5)
        reviews.repository.git("push", "-q", "origin", "main:backup")

        val note = stop("claude")["systemMessage"].toString()

        assertThat(note).contains("5 commits")
    }

    @Test
    fun `notes an unpushed commit from the hour that remind-hours names`() {
        reviews.repository.write("code-slop.toml", "[review]\nrequired = true\nremind-hours = 2\n")
        reviews.repository.commit("chore: remind after two hours\n\n- Remind after two hours")
        val config = Config.committed(reviews.root)
        val committed = reviews.repository.git("log", "-1", "--format=%ct").toLong()
        val due = Instant.ofEpochSecond(committed).plus(Duration.ofHours(2))

        val early = Reminder(reviews.root) { due.minusSeconds(1) }.note(config, "s-1")
        val note = Reminder(reviews.root) { due }.note(config, "s-1")

        assertThat(early).isNull()
        assertThat(note).contains("2 hours")
    }

    @Test
    fun `notes again from the second that is 24 hours after the last note`() {
        commits(5)
        val config = Config.committed(reviews.root)
        val first = Instant.now()
        Reminder(reviews.root) { first }.note(config, "s-1")
        val next = first.plus(Duration.ofDays(1))

        val early = Reminder(reviews.root) { next.minusSeconds(1) }.note(config, "s-1")
        val again = Reminder(reviews.root) { next }.note(config, "s-1")

        assertThat(early).isNull()
        assertThat(again).isNotNull()
    }

    @Test
    fun `tells the user to push the unpushed commits that the review records cover`() {
        val base = reviews.head()
        commits(5)
        reviews.record(base, reviews.head())

        val note = stop("claude")["systemMessage"].toString()

        assertThat(note).contains("5 commits", "cover them")
    }

    @Test
    fun `names the cost of the newer of two reviews`() {
        val base = reviews.head()
        commits(2)
        val middle = reviews.head()
        val run = reviews.run(base, middle)
        reviews.witness(
            "s-1",
            reviews.subagent("r1", mapOf(Briefs.REVIEWER to Reviews.ALL_AREAS), run),
            reviews.subagent("d1", mapOf(Briefs.DISPROVER to ""), run)
        )
        val session = mapOf(WitnessCheck.CLAUDE_SESSION to "s-1")
        val witnessed = reviews.record(base, middle, ReviewRecord.SHORT, env = session)
        commits(3)
        val newer = reviews.record(middle, reviews.head())
        val store = RecordStore(Trees(reviews.root))
        val (older, last) =
            listOf(witnessed, newer).map { outcome ->
                (store.read(checkNotNull(outcome.id)) as RecordStore.Valid).record.cost.toString()
            }

        val note = stop("claude")["systemMessage"].toString()

        assertThat(note).contains(last).doesNotContain(older)
    }

    private companion object {
        const val HOURS = 25L
    }

    @Test
    fun `After-N3 adds no second period after a failure that ends with one`() {
        reviews.repository.write("code-slop.toml", "[review]\nrequired = true\nshort-lines = \"thirty\"\n")
        reviews.repository.commit("chore: set short lines\n\n- Set the short lines")
        reviews.repository.git("push", "-q", "origin", "main")
        reviews.repository.write("code-slop.toml", "[review]\nrequired = true\n")
        reviews.repository.commit("fix: correct short lines\n\n- Correct the short lines")
        commits(4)

        val note = stop("claude")["systemMessage"].toString()

        assertThat(note).contains("short-lines")
        assertThat(note.replace("..HEAD", "")).doesNotContain("..")
    }
}

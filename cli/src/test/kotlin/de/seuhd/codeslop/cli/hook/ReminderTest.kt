package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.json.Json
import de.seuhd.codeslop.cli.review.RecordStore
import de.seuhd.codeslop.cli.review.Reviews
import de.seuhd.codeslop.cli.review.Trees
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
    fun `stays silent below the limits and without review records required`() {
        commits(4)

        val below = stop("claude")
        reviews.repository.write("code-slop.toml", "[review]\nrequired = false\n")
        commits(5)
        val off = stop("codex")

        assertThat(listOf(below, off)).containsOnly(emptyMap<String, Any>())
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

    private companion object {
        const val HOURS = 25L
    }
}

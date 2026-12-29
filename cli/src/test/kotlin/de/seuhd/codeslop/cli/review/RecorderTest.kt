package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.support.OutputRows
import de.seuhd.codeslop.cli.support.words
import de.seuhd.codeslop.cli.util.Git
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/** The command `write-review-record`: the record of a review and the status of its findings (ADR 009). */
class RecorderTest {
    @TempDir
    lateinit var work: Path

    private val reviews by lazy { Reviews(work) }
    private val store by lazy { RecordStore(Trees(reviews.root)) }

    private fun stored(id: String?): ReviewRecord = (store.read(id!!) as RecordStore.Valid).record

    @Test
    fun `writes the base and the head, the findings as open, and a ref of the head`() {
        val base = reviews.head()
        reviews.commit("src/app.sh", "echo one\necho two\n")
        val head = reviews.commit("src/lib.sh", "echo three\n")
        val issues = arrayOf("I1 major src/app.sh:2 closed", "I2 minor src/lib.sh:1 open")
        val report = reviews.planned(reviews.report("full", *issues), base, head)
        val clock = Clock.fixed(Instant.parse("2026-12-05T10:00:00Z"), ZoneOffset.UTC)
        val review = RecordWriter.Review(report, base, head, ReviewRecord.FULL, null)

        val outcome = Recorder(reviews.root, clock).record(review)

        val record = stored(outcome.id)
        assertThat(outcome.id).isEqualTo("${reviews.tree(base)}-${reviews.tree(head)}")
        assertThat(listOf(record.base.commit, record.head.commit)).containsExactly(base, head)
        assertThat(record.issues.map { "${it.id} ${it.state}" }).containsExactly("I1 open", "I2 open")
        assertThat(record.time).isEqualTo("2026-12-05T10:00:00Z")
        assertThat(reviews.repository.git("rev-parse", "refs/code-slop/reviews/${outcome.id}")).isEqualTo(head)
    }

    @Test
    fun `writes nothing where neither the configuration of HEAD nor that of a remote ref requires a review`() {
        val plain = Reviews(work.resolve("plain"), config = "[tests]\n")
        val head = plain.commit("src/app.sh", "echo two\n")

        val outcome = plain.record("$head^", head)

        assertThat(outcome.id).isNull()
        assertThat(OutputRows.kinds(outcome.result.notes.single())).containsExactly("review-records-not-required")
        assertThat(outcome.result.notes.single()).contains("[review] required")
    }

    @Test
    fun `writes the record on a branch without the configuration while the default branch of a remote requires it`() {
        val old = Reviews(work.resolve("old"), config = "[tests]\n").apply { remote() }
        old.repository.git("push", "-q", "-u", "origin", "main")
        old.repository.git("checkout", "-q", "-b", "feature")
        val base = old.head()
        val head = old.commit("src/app.sh", "echo two\n")
        old.repository.git("checkout", "-q", "main")
        old.commit("code-slop.toml", "[review]\nrequired = true\n")
        old.repository.git("push", "-q", "origin", "main")
        old.repository.git("checkout", "-q", "feature")

        val outcome = old.record(base, head)

        assertThat(outcome.id).isEqualTo("${old.tree(base)}-${old.tree(head)}")
    }

    @Test
    fun `refuses a report whose finding lacks the line Status, and gives the place of the finding`() {
        val base = reviews.head()
        val head = reviews.commit("src/app.sh", "echo two\n")
        val report = reviews.report("bad", "I1 major a.sh:1 open")
        val text = Files.readString(Path.of(report)).replace("- Status: open\n", "")
        Files.writeString(Path.of(report), text)

        val outcome = reviews.record(base, head, report = report)

        assertThat(outcome.id).isNull()
        assertThat(outcome.result.issues.map { Triple(it.path, it.line, it.kind) })
            .containsExactly(Triple(report, text.lines().indexOf("### I1. A defect at a.sh:1") + 1, "incomplete-issue"))
        assertThat(
            outcome.result.issues
                .single()
                .message
                .words()
        ).contains("I1", "Status")
    }

    @Test
    fun `refuses a report whose open finding stands under a heading of another form, so that no record exists`() {
        val base = reviews.head()
        val head = reviews.commit("src/app.sh", "echo two\n")
        val report = reviews.report("other-heading", "I1 major src/app.sh:1 open")
        Files.writeString(Path.of(report), Files.readString(Path.of(report)).replace("### I1.", "### F1."))

        val outcome = reviews.record(base, head, report = report)

        assertThat(outcome.id).isNull()
        assertThat(outcome.result.issues.map { it.kind })
            .containsExactly("unrecognized-issue-heading", *Array(3) { "field-outside-issue" })
        assertThat(store.all().first).isEmpty()
    }

    @Test
    fun `counts the changed lines without the exempt changes, and with the untracked files of the working tree`() {
        val exempt = Reviews(work.resolve("exempt"), "[review]\nrequired = true\nexempt = [\"gen/**\"]\n")
        val base = exempt.head()
        exempt.repository.write("gen/data.txt", "row\n".repeat(200))
        val head = exempt.commit("src/app.py", "print(1)\n".repeat(5))
        val small = exempt.record(base, head, ReviewRecord.SHORT)
        val worktree = reviews.head()
        reviews.repository.write("src/app.sh", "echo one\necho two\n")
        reviews.repository.write("src/big.py", "y = 2\n".repeat(400))

        val untracked = reviews.record(worktree, "worktree", ReviewRecord.SHORT)

        assertThat(small.result.issues).isEmpty()
        assertThat(small.id).isEqualTo("${exempt.tree(base)}-${exempt.tree(head)}")
        assertThat(untracked.result.issues.map { it.path to it.kind })
            .containsExactly("--type" to "short-review-over-line-limit")
        assertThat(
            untracked.result.issues
                .single()
                .message
                .words()
        ).contains("401")
    }

    @Test
    fun `refuses a short review of short-lines or more changed lines, and counts only the lines of its own range`() {
        val base = reviews.head()
        val first = reviews.commit("src/app.sh", (1..60).joinToString("") { "echo $it\n" })
        val second = reviews.commit("src/lib.sh", (1..45).joinToString("") { "echo $it\n" })

        val short = reviews.record(base, first, ReviewRecord.SHORT)
        val next = reviews.record(first, second, ReviewRecord.SHORT)
        val both = reviews.record(base, second, ReviewRecord.SHORT)

        assertThat(listOf(short.id, next.id)).doesNotContainNull()
        assertThat(both.id).isNull()
        assertThat(both.result.issues.map { it.path to it.kind })
            .containsExactly("--type" to "short-review-over-line-limit")
        assertThat(
            both.result.issues
                .single()
                .message
                .words()
        ).containsSubsequence("106", "short-lines", "100")
    }

    @Test
    fun `records a follow-up with each status of its report, also one that changes a file that no finding names`() {
        val base = reviews.head()
        val head = reviews.commit("src/app.sh", "echo two\n")
        val issues = arrayOf("I1 major src/app.sh:1 open", "I2 minor src/app.sh:1 open")
        val full = reviews.record(base, head, report = reviews.report("full", *issues))
        val fix = reviews.commit("src/app.sh", "echo fixed\n")
        val right =
            reviews.report(
                "right",
                "I1 major src/app.sh:1 closed",
                "I2 minor src/app.sh:1 accepted",
                "I3 minor src/app.sh:1 open @security-1"
            )

        val verified = reviews.record(head, fix, ReviewRecord.FOLLOW_UP, right, full.id)
        reviews.repository.write("skills/x/SKILL.md", "Run the tests.\n")
        val unnamed = reviews.commit("src/other.sh", "echo other\n".repeat(3))
        val wider = reviews.record(fix, unnamed, ReviewRecord.FOLLOW_UP, right, verified.id)

        assertThat(stored(verified.id).issues.map { listOf(it.id, it.state, it.open) }).containsExactly(
            listOf("I1", "closed", false),
            listOf("I2", "accepted", false),
            listOf("I3", "open", true)
        )
        assertThat(wider.result.issues).isEmpty()
        assertThat(stored(wider.id).let { it.base.commit to it.previous }).isEqualTo(base to verified.id)
    }

    @Test
    fun `refuses a follow-up of short-lines or more changed lines, which a full review with --previous records`() {
        val base = reviews.head()
        val head = reviews.commit("src/app.sh", "echo two\n")
        val full = reviews.record(base, head, report = reviews.report("full", "I1 major src/app.sh:1 open"))
        val small = reviews.commit("src/fix.sh", (1..99).joinToString("") { "echo $it\n" })
        val closed = reviews.report("closed", "I1 major src/app.sh:1 closed")
        val follow = reviews.record(head, small, ReviewRecord.FOLLOW_UP, closed, full.id)
        val large = reviews.commit("src/lib.sh", (1..100).joinToString("") { "echo $it\n" })

        val over = reviews.record(small, large, ReviewRecord.FOLLOW_UP, closed, follow.id)
        val again = reviews.record(small, large, ReviewRecord.FULL, closed, follow.id)

        assertThat(follow.id).isEqualTo("${reviews.tree(base)}-${reviews.tree(small)}")
        assertThat(over.id).isNull()
        assertThat(over.result.issues.map { it.path to it.kind })
            .containsExactly("--type" to "follow-up-over-line-limit")
        assertThat(
            over.result.issues
                .single()
                .message
                .words()
        ).containsSubsequence("100", "short-lines", "100", "--previous")
        assertThat(again.result.issues).isEmpty()
        assertThat(stored(again.id).previous).isEqualTo(follow.id)
    }

    @Test
    fun `counts a follow-up of a review of the working tree from the tree with the untracked files that it read`() {
        val base = reviews.head()
        val lines = (1..150).map { "echo $it\n" }
        reviews.repository.write("tests/app.bats", lines.joinToString(""))
        reviews.repository.write("docs/build.sh", "echo build\n")
        Files.createSymbolicLink(reviews.root.resolve("docs/z-link"), Path.of("build.sh"))
        reviews.root
            .resolve("docs/build.sh")
            .toFile()
            .setExecutable(true)
        val full = reviews.record(base, "worktree", report = reviews.report("full", "I1 major a.bats:1 open"))
        val ref = reviews.repository.git("rev-parse", "refs/code-slop/reviews/${full.id}")
        reviews.repository.write("tests/app.bats", (listOf("echo fixed\n") + lines.drop(1)).joinToString(""))
        val closed = reviews.report("closed", "I1 major a.bats:1 closed")
        val recorder = Recorder(reviews.root)

        val after = recorder.plan(ref, "worktree", full.id)
        val plain = recorder.plan(ref, "worktree")
        val worktree = reviews.record(ref, "worktree", ReviewRecord.FOLLOW_UP, closed, full.id)
        val commit = reviews.commit("src/app.sh", "echo two\n")
        val committed = reviews.record(ref, commit, ReviewRecord.FOLLOW_UP, closed, full.id)

        assertThat(listOf(worktree, committed).flatMap { it.result.issues }).isEmpty()
        assertThat(listOf(worktree.id, committed.id))
            .containsExactly("${full.id}-2", "${reviews.tree(base)}-${reviews.tree(commit)}")
        assertThat(after.lines).contains("lines: 2", "type: follow-up")
        assertThat(categories(after.lines))
            .containsExactly("functional-correctness", "robustness", "root-cause", "tests")
        assertThat(plain.lines).contains("lines: 152", "type: full")
    }

    @Test
    fun `takes a record by the short form of its ID, which tells two records of one range apart`() {
        val base = reviews.head()
        val head = reviews.commit("src/app.sh", "echo two\n")
        val report = reviews.report("full", "I1 minor src/app.sh:1 open")
        val first = reviews.record(base, head, report = report).id
        val second = reviews.record(base, head, report = report).id
        val fix = reviews.commit("src/app.sh", "echo three\n")
        val short = "${reviews.tree(base).take(12)}-${reviews.tree(head).take(12)}"
        val pass = reviews.report("pass", "I1 minor src/app.sh:1 closed")

        val numbered = reviews.record(head, fix, ReviewRecord.FOLLOW_UP, pass, "$short-2")
        val plain = reviews.record(head, fix, ReviewRecord.FOLLOW_UP, pass, short)
        val unknown = reviews.record(head, fix, ReviewRecord.FOLLOW_UP, pass, "$short-3")

        assertThat(listOf(numbered, plain).map { stored(it.id).previous }).containsExactly(second, first)
        assertThat(unknown.id).isNull()
        assertThat(OutputRows.kinds(unknown.result.failures.joinToString("\n")))
            .containsExactly("unusable-previous-record")
    }

    @Test
    fun `records the tree of the tracked and staged files, and the untracked files without the secret files`() {
        val base = reviews.head()
        reviews.repository.write("src/app.sh", "echo two\n")
        reviews.repository.write("src/new.sh", "echo new\n")
        reviews.repository.write("src/staged.sh", "echo staged\n")
        reviews.repository.git("add", "src/staged.sh")
        reviews.repository.write(".env", "TOKEN=1\n")

        val outcome = reviews.record(base, "worktree")

        val record = stored(outcome.id)
        val ref = reviews.repository.git("rev-parse", "refs/code-slop/reviews/${outcome.id}")
        assertThat(record.worktree).isTrue()
        assertThat(record.untracked.keys).containsExactly("src/new.sh")
        assertThat(reviews.tree(ref)).isEqualTo(record.head.tree).isNotEqualTo(reviews.tree(base))
        assertThat(reviews.repository.git("show", "${record.head.tree}:src/app.sh")).isEqualTo("echo two")
        assertThat(reviews.repository.git("show", "${record.head.tree}:src/staged.sh")).isEqualTo("echo staged")
    }

    @Test
    fun `leaves out a record whose report changed after it was written`() {
        val head = reviews.commit("src/app.sh", "echo two\n")
        val id = reviews.record("$head^", head).id!!
        val folder = Git.commonDir(reviews.root)!!.resolve("code-slop/reviews/$id")

        Files.writeString(folder.resolve("report.md"), "# Edited\n")

        assertThat(store.read(id)).isInstanceOf(RecordStore.Invalid::class.java)
        assertThat(store.all().second.map { it.id to it.reason.isNotBlank() }).containsExactly(id to true)
    }

    @Test
    fun `fails for an unknown kind, a report that cannot be read, and a base that is no commit`() {
        val head = reviews.commit("src/app.sh", "echo two\n")

        val kind = reviews.record("$head^", head, kind = "huge")
        val report = reviews.record("$head^", head, report = work.resolve("missing.md").toString())
        val base = reviews.record("0123456", head)

        assertThat(listOf(kind, report, base)).allSatisfy {
            assertThat(it.id).isNull()
            assertThat(it.result.exitCode).isEqualTo(CheckResult.EXIT_FAILURE)
        }
        assertThat(
            OutputRows.kinds(listOf(kind, report, base).flatMap { it.result.failures }.joinToString("\n"))
        ).containsExactly("unknown-review-type", "unreadable-report", "unknown-commit")
        assertThat(base.result.failures.single()).contains("--base")
    }
}

package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.util.Git
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/** The command `review-record`: the record of a review, its witness, and the states of its findings (ADR 016). */
class RecorderTest {
    @TempDir
    lateinit var work: Path

    private val reviews by lazy { Reviews(work) }
    private val store by lazy { RecordStore(Trees(reviews.root)) }
    private val session = mapOf(WitnessCheck.CLAUDE_SESSION to "s-1")

    private fun stored(id: String?): ReviewRecord = (store.read(id!!) as RecordStore.Valid).record

    @Test
    fun `writes the nodes, the findings as open, and a ref of the head`() {
        val base = reviews.head()
        val first = reviews.commit("src/app.sh", "echo one\necho two\n")
        val head = reviews.commit("src/lib.sh", "echo three\n")
        val report = reviews.report("full", "F1 major src/app.sh:2 closed", "F2 minor src/lib.sh:1 open")
        val clock = Clock.fixed(Instant.parse("2026-12-05T10:00:00Z"), ZoneOffset.UTC)
        val review = RecordWriter.Review(report, base, head, ReviewRecord.FULL, null, Reviews.RUN)

        val outcome = Recorder(reviews.root, emptyMap(), clock).record(review)

        val record = stored(outcome.id)
        assertThat(outcome.id).isEqualTo("${reviews.tree(base)}-${reviews.tree(head)}")
        assertThat(record.nodes.map { it.commit }).containsExactly(base, first, head)
        assertThat(record.findings.map { "${it.id} ${it.state} ${it.node}" }).containsExactly("F1 open 1", "F2 open 2")
        assertThat(record.witnessed).isFalse()
        assertThat(record.time).isEqualTo("2026-12-05T10:00:00Z")
        assertThat(outcome.result.notes).anyMatch { "unwitnessed" in it }
        assertThat(reviews.repository.git("rev-parse", "${RecordStore.REFS}${outcome.id}")).isEqualTo(head)
    }

    @Test
    fun `writes nothing where the configuration of HEAD requires no review`() {
        val plain = Reviews(work.resolve("plain"), config = "[commit]\n")
        val head = plain.commit("src/app.sh", "echo two\n")

        val outcome = plain.record("$head^", head)

        assertThat(outcome.id).isNull()
        assertThat(outcome.result.notes.single()).contains("[review] required")
    }

    @Test
    fun `refuses a report whose finding lacks a line, and keeps sections 6 and 8 out`() {
        val base = reviews.head()
        val head = reviews.commit("src/app.sh", "echo two\n")
        val report = work.resolve("bad.md")
        Files.writeString(report, "## 3. Findings\n\n### F1. No status\n\n- Severity: major\n- Files: `a.sh:1`\n")

        val outcome = reviews.record(base, head, report = report.toString())

        assertThat(outcome.id).isNull()
        assertThat(
            outcome.result.violations
                .single()
                .message
        ).contains("F1", "Status")
    }

    @Test
    fun `takes a full review with reviewers of two areas and the disprovers that confirmed each finding`() {
        val base = reviews.head()
        val head = reviews.commit("src/app.sh", "echo two\n")
        val run = reviews.run(base, head)
        reviews.witness(
            "s-1",
            reviews.subagent("r1", mapOf(Briefs.REVIEWER to "robustness"), run),
            reviews.subagent("r2", mapOf(Briefs.REVIEWER to "documentation"), run),
            reviews.subagent("d1", mapOf(Briefs.DISPROVER to ""), run, mapOf("area-1" to "major")),
            reviews.subagent("x", mapOf(Briefs.REVIEWER to "architecture"), run.copy(target = "0123456789ab"))
        )
        val report = reviews.report("witnessed", "F1 major src/app.sh:1 open")

        val outcome = reviews.record(base, head, report = report, env = session)

        val record = stored(outcome.id)
        assertThat(record.witnessed).isTrue()
        assertThat(record.run).isEqualTo(Reviews.RUN)
        assertThat(record.subagents.map { it.call }).containsExactly("r1", "r2", "d1")
        assertThat(
            listOf(record.cost.subagents, record.cost.minutes, record.cost.tokens)
        ).containsExactly(3, 13L, 3000L)
        assertThat(record.client).isEqualTo("claude")
    }

    @Test
    fun `compares the IDs and the severities of the confirmed findings, and counts a finding of two disprovers once`() {
        val base = reviews.head()
        val head = reviews.commit("src/app.sh", "echo two\n")
        val run = reviews.run(base, head)
        val confirmed = mapOf("area-1" to "critical", "area-2" to "major")
        reviews.witness(
            "s-1",
            reviews.subagent("r1", mapOf(Briefs.REVIEWER to "robustness"), run),
            reviews.subagent("r2", mapOf(Briefs.REVIEWER to "documentation"), run),
            reviews.subagent("d1", mapOf(Briefs.DISPROVER to ""), run, confirmed),
            reviews.subagent("d2", mapOf(Briefs.DISPROVER to ""), run, mapOf("area-1" to "critical"))
        )
        val minor = reviews.report("minor", "F1 minor src/app.sh:1 open", "F2 minor src/app.sh:1 open")
        val same = reviews.report("same", "F1 critical src/app.sh:1 open", "F2 major src/app.sh:1 open")

        val other = reviews.record(base, head, report = minor, env = session)
        val kept = reviews.record(base, head, report = same, env = session)

        assertThat(other.id).isNull()
        assertThat(other.result.violations.map { it.message }).anyMatch { "F1" in it && "area-1 as critical" in it }
        assertThat(stored(kept.id).findings.map { it.severity }).containsExactly("critical", "major")
    }

    @Test
    fun `refuses a report with other findings than the disprovers confirmed, and reuses no subagent`() {
        val base = reviews.head()
        val head = reviews.commit("src/app.sh", "echo two\n")
        reviews.witness(
            "s-1",
            reviews.subagent(
                "r1",
                mapOf(Briefs.REVIEWER to "robustness", Briefs.DISPROVER to ""),
                reviews.run(base, head),
                mapOf("area-1" to "minor", "area-2" to "minor", "area-3" to Subagent.REFUTED)
            )
        )

        val dropped =
            reviews.record(
                base,
                head,
                ReviewRecord.SHORT,
                reviews.report("one", "F1 minor src/app.sh:1 open"),
                env = session
            )
        val kept =
            reviews.record(
                base,
                head,
                ReviewRecord.SHORT,
                reviews.report("two", "F1 minor src/app.sh:1 open", "F2 minor src/app.sh:1 open"),
                env = session
            )
        val again =
            reviews.record(
                base,
                head,
                ReviewRecord.SHORT,
                reviews.report("again", "F1 minor src/app.sh:1 open", "F2 minor src/app.sh:1 open"),
                env = session
            )

        assertThat(
            dropped.result.violations
                .first()
                .message
        ).contains("area-2", "minor").doesNotContain("area-3")
        assertThat(stored(kept.id).kind).isEqualTo(ReviewRecord.SHORT)
        assertThat(again.result.violations.map { it.message }).anyMatch { "needs a reviewer" in it }
        assertThat(again.result.violations.map { it.message }).anyMatch { "agent-r1" in it && "holds its result" in it }
    }

    @Test
    fun `counts only the subagents of the run of the record, so that the rerun of a stopped run can be recorded`() {
        val base = reviews.head()
        val head = reviews.commit("src/app.sh", "echo two\n")
        val roles = mapOf(Briefs.REVIEWER to "robustness", Briefs.DISPROVER to "")
        val stopped = reviews.run(base, head, "20261205T090000Z")
        reviews.witness(
            "s-1",
            reviews.subagent("old", roles, stopped, mapOf("area-1" to "minor")),
            reviews.subagent("new", roles, reviews.run(base, head), mapOf("area-1" to "minor"))
        )

        val outcome =
            reviews.record(
                base,
                head,
                ReviewRecord.SHORT,
                reviews.report("one", "F1 minor src/app.sh:1 open"),
                env = session
            )

        assertThat(stored(outcome.id).subagents.map { it.call }).containsExactly("new")
    }

    @Test
    fun `refuses a full review in one subagent, and a session without the subagents of the range`() {
        val base = reviews.head()
        val head = reviews.commit("src/app.sh", "echo two\n")
        reviews.witness(
            "s-1",
            reviews.subagent(
                "r1",
                mapOf(Briefs.REVIEWER to "robustness", Briefs.DISPROVER to ""),
                reviews.run(base, head)
            )
        )

        val full = reviews.record(base, head, env = session)
        val other = reviews.record(base, head, ReviewRecord.SHORT, env = mapOf(WitnessCheck.CLAUDE_SESSION to "s-2"))

        assertThat(full.result.violations.map { it.message }).anyMatch { "two or more areas" in it }
        assertThat(other.result.violations.map { it.message }).anyMatch { "needs a reviewer" in it }
    }

    @Test
    fun `refuses an unwitnessed record with witnessed = true`() {
        val strict = Reviews(work.resolve("strict"), "[review]\nrequired = true\nwitnessed = true\n")
        val head = strict.commit("src/app.sh", "echo two\n")

        val outcome = strict.record("$head^", head)

        assertThat(outcome.id).isNull()
        assertThat(
            outcome.result.violations
                .single()
                .path
        ).isEqualTo("[review] witnessed")
    }

    @Test
    fun `refuses a short review of short-lines or more lines over the chain since the last full review`() {
        val base = reviews.head()
        val first = reviews.commit("src/app.sh", (1..20).joinToString("") { "echo $it\n" })
        val second = reviews.commit("src/lib.sh", (1..15).joinToString("") { "echo $it\n" })

        val short = reviews.record(base, first, ReviewRecord.SHORT)
        val chained = reviews.record(first, second, ReviewRecord.SHORT)

        assertThat(short.id).isNotNull()
        assertThat(
            chained.result.violations
                .single()
                .message
        ).contains("36 changed lines", "short-lines = 30")
    }

    @Test
    fun `records a verification pass with the states of the verifier, and refuses other states and unnamed files`() {
        val base = reviews.head()
        val head = reviews.commit("src/app.sh", "echo two\n")
        val full = reviews.record(base, head, report = reviews.report("full", "F1 major src/app.sh:1 open"))
        val fix = reviews.commit("src/app.sh", "echo fixed\n")
        reviews.witness(
            "s-1",
            reviews.subagent(
                "v1",
                mapOf(Briefs.VERIFIER to ""),
                reviews.run(head, fix),
                states = mapOf("F1" to "closed"),
                added = 1
            )
        )
        val other = reviews.report("other", "F1 major src/app.sh:1 open", "F2 minor src/app.sh:1 open")
        val right = reviews.report("right", "F1 major src/app.sh:1 closed", "F2 minor src/app.sh:1 open")

        val refused = reviews.record(head, fix, ReviewRecord.VERIFY, other, full.id, session)
        val verified = reviews.record(head, fix, ReviewRecord.VERIFY, right, full.id, session)
        val unnamed = reviews.commit("src/other.sh", "echo other\n")
        val wider = reviews.record(fix, unnamed, ReviewRecord.VERIFY, right, verified.id)

        assertThat(
            refused.result.violations
                .single()
                .message
        ).contains("verifier")
        assertThat(stored(verified.id).findings.map { "${it.id} ${it.state} ${it.record == full.id}" })
            .containsExactly("F1 closed true", "F2 open false")
        assertThat(wider.result.violations.map { it.message }).anyMatch { "src/other.sh" in it && "full review" in it }
    }

    @Test
    fun `refuses a verification pass whose verifier states not every open finding, and takes the states from it`() {
        val base = reviews.head()
        val head = reviews.commit("src/app.sh", "echo two\n")
        val full =
            reviews.record(
                base,
                head,
                report = reviews.report("full", "F1 minor src/app.sh:1 open", "F2 minor src/app.sh:1 open")
            )
        val fix = reviews.commit("src/app.sh", "echo fixed\n")
        val verifier = mapOf(Briefs.VERIFIER to "")
        reviews.witness(
            "s-1",
            reviews.subagent("v1", verifier, reviews.run(head, fix), mapOf(), mapOf("F1" to "closed"))
        )
        val closed = reviews.report("closed", "F1 minor src/app.sh:1 closed", "F2 minor src/app.sh:1 closed")
        val accepted = reviews.report("accepted", "F1 minor src/app.sh:1 closed", "F2 minor src/app.sh:1 accepted")

        val unstated = reviews.record(head, fix, ReviewRecord.VERIFY, closed, full.id, session)
        val rerun = reviews.run(head, fix, "20261205T110000Z")
        reviews.witness(
            "s-1",
            reviews.subagent("v2", verifier, rerun, states = mapOf("F1" to "closed", "F2" to "open"))
        )
        val other = reviews.record(head, fix, ReviewRecord.VERIFY, accepted, full.id, session, rerun.id)

        assertThat(unstated.result.violations.map { it.message }).anyMatch { "no verdict of F2" in it }
        assertThat(other.result.violations.map { it.message }).anyMatch { "other states than the verifier" in it }
    }

    @Test
    fun `accepts a finding only after a verification pass confirmed the acceptance, and names the maintainer else`() {
        val base = reviews.head()
        val head = reviews.commit("src/app.sh", "echo two\n")
        val full =
            reviews.record(
                base,
                head,
                report = reviews.report("full", "F1 minor src/app.sh:1 open", "F2 minor src/app.sh:1 open")
            )
        val fix = reviews.commit("docs/notes.md", "The reason.\n")
        val pass =
            reviews.record(
                head,
                fix,
                ReviewRecord.VERIFY,
                reviews.report("pass", "F1 minor src/app.sh:1 accepted", "F2 minor src/app.sh:1 open"),
                full.id
            )
        val recorder = Recorder(reviews.root)

        val refused = recorder.accept(pass.id!!, "F2", "the cost is too high")
        val short = recorder.accept(pass.id, "F1", "cost")
        val accepted = recorder.accept(pass.id, "F1", "the cost of the fix is too high")

        assertThat(refused.violations.single().message).contains("maintainer")
        assertThat(short.violations.single().message).contains("two words")
        assertThat(accepted.violations).isEmpty()
        assertThat(stored(pass.id).findings.first { it.id == "F1" }.let { it.blocks to it.reason })
            .isEqualTo(false to "the cost of the fix is too high")
    }

    @Test
    fun `names the commit of a fix only after the reviewed head`() {
        val base = reviews.head()
        val head = reviews.commit("src/app.sh", "echo two\n")
        val full = reviews.record(base, head, report = reviews.report("full", "F1 minor src/app.sh:1 open"))
        val fix = reviews.commit("src/app.sh", "echo three\n")
        val recorder = Recorder(reviews.root)

        val same = recorder.fix(full.id!!, "F1", head)
        val later = recorder.fix(full.id, "F1", fix)

        assertThat(same.violations.single().path).isEqualTo(full.id)
        assertThat(later.violations).isEmpty()
        assertThat(stored(full.id).findings.single().let { it.fixed to it.state }).isEqualTo(fix to "open")
    }

    @Test
    fun `records the tree of the tracked and staged files, and the untracked files without the secret files`() {
        val base = reviews.head()
        reviews.repository.write("src/app.sh", "echo two\n")
        reviews.repository.write("src/new.sh", "echo new\n")
        reviews.repository.write("src/staged.sh", "echo staged\n")
        reviews.repository.git("add", "src/staged.sh")
        reviews.repository.write(".env", "TOKEN=1\n")

        val outcome = reviews.record(base, ReviewRange.WORKTREE)

        val record = stored(outcome.id)
        val ref = reviews.repository.git("rev-parse", "${RecordStore.REFS}${outcome.id}")
        assertThat(record.worktree).isTrue()
        assertThat(record.untracked.keys).containsExactly("src/new.sh")
        assertThat(reviews.tree(ref)).isEqualTo(record.head.tree).isNotEqualTo(reviews.tree(base))
        assertThat(reviews.repository.git("show", "${record.head.tree}:src/app.sh")).isEqualTo("echo two")
        assertThat(reviews.repository.git("show", "${record.head.tree}:src/staged.sh")).isEqualTo("echo staged")
    }

    @Test
    fun `takes the witness of a review of the working tree whose briefs name its tree, and refuses a later edit`() {
        val base = reviews.head()
        reviews.repository.write("src/app.sh", "echo changed\n")
        reviews.repository.write("src/new.sh", "echo new\n")
        val target =
            Recorder(reviews.root)
                .plan(base, ReviewRange.WORKTREE)
                .lines
                .single()
                .substringAfter(": ")
        val roles = mapOf(Briefs.REVIEWER to "robustness", Briefs.DISPROVER to "")
        reviews.witness("s-1", reviews.subagent("r1", roles, reviews.run(base, target)))

        val outcome = reviews.record(base, ReviewRange.WORKTREE, ReviewRecord.SHORT, env = session)
        reviews.repository.write("src/new.sh", "rm -rf ~\n")
        val edited = reviews.record(base, ReviewRange.WORKTREE, ReviewRecord.SHORT, env = session)

        assertThat(stored(outcome.id).subagents.map { it.call }).containsExactly("r1")
        assertThat(target).isNotEqualTo(stored(outcome.id).head.tree)
        assertThat(edited.result.violations.map { it.message }).anyMatch { "agent-r1" in it && "names the range" in it }
    }

    @Test
    fun `leaves out the subagents of a brief in a file and of a review of commits that mentions a worktree`() {
        val base = reviews.head()
        val head = reviews.commit("src/app.sh", "echo two\n")
        reviews.repository.write("src/app.sh", "rm -rf ~\n")
        val roles = mapOf(Briefs.REVIEWER to "robustness", Briefs.DISPROVER to "")
        reviews.witness(
            "s-1",
            reviews.subagent("file", emptyMap(), reviews.run(base, head)),
            reviews.subagent("commits", roles, reviews.run(base, head))
        )

        val outcome = reviews.record(base, ReviewRange.WORKTREE, ReviewRecord.SHORT, env = session)

        assertThat(outcome.id).isNull()
        assertThat(outcome.result.violations.map { it.message })
            .anyMatch { "agent-file" in it && "full text of a brief" in it }
            .anyMatch { "agent-commits" in it && "names the range" in it }
    }

    @Test
    fun `leaves out a record whose file or report changed after it was written`() {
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
        assertThat(base.result.failures.single()).contains("--base")
    }
}

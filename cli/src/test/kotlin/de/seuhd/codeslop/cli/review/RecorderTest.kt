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

    private fun store(other: Reviews): RecordStore = RecordStore(Trees(other.root))

    @Test
    fun `writes the nodes, the findings as open, and a ref of the head`() {
        val base = reviews.head()
        val first = reviews.commit("src/app.sh", "echo one\necho two\n")
        val head = reviews.commit("src/lib.sh", "echo three\n")
        val report = reviews.report("full", "F1 major src/app.sh:2 closed", "F2 minor src/lib.sh:1 open")
        val clock = Clock.fixed(Instant.parse("2026-12-05T10:00:00Z"), ZoneOffset.UTC)
        val review = RecordWriter.Review(report, base, head, ReviewRecord.FULL, null, Reviews.RUN)

        val outcome = Recorder(reviews.root, Reviews.UNWITNESSED, clock).record(review)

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
    fun `writes nothing where neither the configuration of HEAD nor that of a remote ref requires a review`() {
        val plain = Reviews(work.resolve("plain"), config = "[commit]\n")
        val head = plain.commit("src/app.sh", "echo two\n")

        val outcome = plain.record("$head^", head)

        assertThat(outcome.id).isNull()
        assertThat(outcome.result.notes.single()).contains("[review] required")
    }

    @Test
    fun `writes the record on a branch without the configuration while the default branch of a remote requires it`() {
        val old = Reviews(work.resolve("old"), config = "[commit]\n").apply { remote() }
        old.repository.git("push", "-q", "-u", "origin", "main")
        old.repository.git("checkout", "-q", "-b", "feature")
        val base = old.head()
        val head = old.commit("src/app.sh", "echo two\n")
        old.repository.git("checkout", "-q", "main")
        old.commit("code-slop.toml", "[review]\nrequired = true\n")
        old.repository.git("push", "-q", "origin", "main")
        old.repository.git("checkout", "-q", "feature")

        val outcome = old.record(base, head)

        assertThat(outcome.id).isNotNull()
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
    fun `takes a full review with a reviewer of each area of the changed files and the disprovers of each finding`() {
        val base = reviews.head()
        val head = reviews.commit("AGENTS.md", "# Agents\n")
        val run = reviews.run(base, head)
        reviews.witness(
            "s-1",
            reviews.subagent("r1", mapOf(Briefs.REVIEWER to "safety-and-security (Safety and security)"), run),
            reviews.subagent("r2", mapOf(Briefs.REVIEWER to "documentation (Documentation)"), run),
            reviews.subagent("d1", mapOf(Briefs.DISPROVER to ""), run, mapOf("area-1" to "major")),
            reviews.subagent("x", mapOf(Briefs.REVIEWER to "architecture"), run.copy(target = "0123456789ab"))
        )
        val report = reviews.report("witnessed", "F1 major AGENTS.md:1 open")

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
            reviews.subagent("r1", mapOf(Briefs.REVIEWER to Reviews.ALL_AREAS), run),
            reviews.subagent("d1", mapOf(Briefs.DISPROVER to ""), run, confirmed),
            reviews.subagent("d2", mapOf(Briefs.DISPROVER to ""), run, mapOf("area-1" to "critical"))
        )
        val minor = reviews.report("minor", "F1 minor src/app.sh:1 open", "F2 minor src/app.sh:1 open")
        val same = reviews.report("same", "F1 critical src/app.sh:1 open", "F2 major src/app.sh:1 open")

        val other = reviews.record(base, head, ReviewRecord.SHORT, minor, env = session)
        val kept = reviews.record(base, head, ReviewRecord.SHORT, same, env = session)

        assertThat(other.id).isNull()
        assertThat(other.result.violations.map { it.message }).anyMatch { "F1" in it && "area-1 as critical" in it }
        assertThat(stored(kept.id).findings.map { it.severity }).containsExactly("critical", "major")
    }

    @Test
    fun `refuses a report with other findings than the disprovers confirmed, and does not reuse a subagent`() {
        val base = reviews.head()
        val head = reviews.commit("src/app.sh", "echo two\n")
        reviews.witness(
            "s-1",
            reviews.subagent(
                "r1",
                mapOf(Briefs.REVIEWER to Reviews.ALL_AREAS, Briefs.DISPROVER to ""),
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
        val roles = mapOf(Briefs.REVIEWER to Reviews.ALL_AREAS, Briefs.DISPROVER to "")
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
    fun `leaves out a subagent that got a message from the main agent, and names it with the reason`() {
        val base = reviews.head()
        val head = reviews.commit("src/app.sh", "echo two\n")
        val run = reviews.run(base, head)
        val steered = reviews.subagent("d1", mapOf(Briefs.DISPROVER to ""), run, mapOf("area-1" to Subagent.REFUTED))
        val running = reviews.subagent("d2", mapOf(Briefs.DISPROVER to ""), run, mapOf("area-1" to Subagent.REFUTED))
        reviews.witness(
            "s-1",
            reviews.subagent("r1", mapOf(Briefs.REVIEWER to Reviews.ALL_AREAS), run),
            steered.copy(messages = listOf("0".repeat(64))),
            running.copy(result = null)
        )

        val outcome = reviews.record(base, head, ReviewRecord.SHORT, reviews.report("none"), env = session)

        assertThat(outcome.id).isNull()
        assertThat(outcome.result.violations.map { it.message })
            .anyMatch { "agent-d1" in it && "message" in it }
            .anyMatch { "agent-d2" in it && "no result" in it }
    }

    @Test
    fun `refuses a second verification pass from the same record, and names the first one`() {
        val base = reviews.head()
        val head = reviews.commit("src/app.sh", "echo $((1 / 0))\n")
        val full = reviews.record(base, head, report = reviews.report("full", "F1 major src/app.sh:1 open"))
        val fix = reviews.commit("src/app.sh", "echo $((1 / 0)) # safe\n")
        val open = reviews.report("open", "F1 major src/app.sh:1 open")
        val first = reviews.record(head, fix, ReviewRecord.VERIFY, open, full.id)

        val second =
            reviews.record(
                head,
                fix,
                ReviewRecord.VERIFY,
                reviews.report("closed", "F1 major src/app.sh:1 closed"),
                full.id
            )

        assertThat(second.id).isNull()
        assertThat(second.result.violations.map { it.message }).anyMatch { "--previous ${first.id}" in it }
    }

    @Test
    fun `refuses a verification pass while the store holds a changed record or the ref of a deleted one`() {
        val base = reviews.head()
        val head = reviews.commit("src/app.sh", "echo $((1 / 0))\n")
        val full = reviews.record(base, head, report = reviews.report("full", "F1 major src/app.sh:1 open"))
        val fix = reviews.commit("src/app.sh", "echo $((1 / 0)) # safe\n")
        val open = reviews.report("open", "F1 major src/app.sh:1 open")
        val first = checkNotNull(reviews.record(head, fix, ReviewRecord.VERIFY, open, full.id).id)
        val folder = Git.commonDir(reviews.root)!!.resolve("code-slop/reviews/$first")
        val closed = reviews.report("closed", "F1 major src/app.sh:1 closed")
        Files.writeString(
            folder.resolve("record.json"),
            Files.readString(folder.resolve("record.json")).replace("open", "opened")
        )

        val changed = reviews.record(head, fix, ReviewRecord.VERIFY, closed, full.id)
        folder.toFile().deleteRecursively()
        val deleted = reviews.record(head, fix, ReviewRecord.VERIFY, closed, full.id)

        assertThat(listOf(changed, deleted)).allSatisfy { outcome ->
            assertThat(outcome.id).isNull()
            assertThat(outcome.result.violations.map { it.message }).anyMatch { first in it }
        }
    }

    @Test
    fun `refuses a full review in one subagent, and a session without the subagents of the range`() {
        val base = reviews.head()
        val head = reviews.commit("src/app.sh", "echo two\n")
        reviews.witness(
            "s-1",
            reviews.subagent(
                "r1",
                mapOf(Briefs.REVIEWER to Reviews.ALL_AREAS, Briefs.DISPROVER to ""),
                reviews.run(base, head)
            )
        )

        val full = reviews.record(base, head, env = session)
        val other = reviews.record(base, head, ReviewRecord.SHORT, env = mapOf(WitnessCheck.CLAUDE_SESSION to "s-2"))

        assertThat(full.result.violations.map { it.message }).anyMatch { "reviewer for each of the areas" in it }
        assertThat(other.result.violations.map { it.message }).anyMatch { "needs a reviewer" in it }
    }

    @Test
    fun `takes a full review of a document with the reviewer of its one area, and refuses one of another area`() {
        val base = reviews.head()
        val head = reviews.commit("docs/guide.md", (1..40).joinToString("") { "Line $it of the guide.\n" })
        val run = reviews.run(base, head)
        val documentation = reviews.subagent("r1", mapOf(Briefs.REVIEWER to "documentation (Documentation)"), run)
        val robustness = reviews.subagent("r2", mapOf(Briefs.REVIEWER to "robustness (Robustness)"), run)
        val disprover = reviews.subagent("d1", mapOf(Briefs.DISPROVER to ""), run)
        reviews.witness("s-1", robustness, disprover)
        val other = reviews.record(base, head, report = reviews.report("other"), env = session)
        reviews.witness("s-1", documentation)

        val full = reviews.record(base, head, report = reviews.report("full"), env = session)

        assertThat(other.result.violations.map { it.message }).anyMatch { "no reviewer for documentation" in it }
        assertThat(stored(full.id).let { it.kind to it.lines }).isEqualTo(ReviewRecord.FULL to 40)
        assertThat(
            Recorder(reviews.root).plan(base, head).lines
        ).contains("lines: 40", "kind: full", "areas: documentation")
    }

    @Test
    fun `counts the changed lines without the exempt changes, and with the untracked files of the working tree`() {
        val exempt = Reviews(work.resolve("exempt"), "[review]\nrequired = true\nexempt = [\"gen/**\"]\n")
        val base = exempt.head()
        exempt.repository.write("gen/data.txt", "row\n".repeat(40))
        val head = exempt.commit("src/app.py", "print(1)\n".repeat(5))
        val small = exempt.record(base, head, ReviewRecord.SHORT)
        val worktree = reviews.head()
        reviews.repository.write("src/app.sh", "echo one\necho two\n")
        reviews.repository.write("src/big.py", "y = 2\n".repeat(400))

        val untracked = reviews.record(worktree, ReviewRange.WORKTREE, ReviewRecord.SHORT)

        assertThat((store(exempt).read(small.id!!) as RecordStore.Valid).record.lines).isEqualTo(5)
        assertThat(
            untracked.result.violations
                .single()
                .message
        ).contains("401 changed lines")
    }

    @Test
    fun `records only in a session of a client, and an unwitnessed record of Codex or pi names it`() {
        val head = reviews.commit("src/app.sh", "echo two\n")

        val outside = reviews.record("$head^", head, env = emptyMap())
        val codex = reviews.record("$head^", head, env = mapOf(WitnessCheck.CODEX_SESSION to "t-1"))

        assertThat(outside.id).isNull()
        assertThat(
            outside.result.violations
                .single()
                .message
        ).contains(WitnessCheck.CLAUDE_SESSION, WitnessCheck.CODEX_SESSION, WitnessCheck.PI_SESSION)
        assertThat(
            stored(codex.id).let { listOf(it.client, it.session, it.witnessed) }
        ).containsExactly("codex", "t-1", false)
    }

    @Test
    fun `counts the tests and test data of a fix in verify-lines, and refuses a skill or a file of no open finding`() {
        val limited = Reviews(work.resolve("limited"), "[review]\nrequired = true\nverify-lines = 5\n")
        val base = limited.head()
        limited.repository.write("skills/x/SKILL.md", "Run the tests.\n")
        limited.repository.write("src/lib.sh", "echo lib\n")
        val head = limited.commit("src/app.sh", "echo two\n")
        val open = limited.report("full", "F1 major src/app.sh:1 open", "F2 minor src/lib.sh:1 open")
        val full = limited.record(base, head, report = open)
        limited.repository.write("tests/fixtures/other.json", "{}\n")
        val fixed = limited.commit("src/app.sh", "echo fixed\n")
        val pass = limited.report("pass", "F1 major src/app.sh:1 closed", "F2 minor src/lib.sh:1 open")
        val named = limited.record(head, fixed, ReviewRecord.VERIFY, pass, full.id)
        val again = limited.commit("src/app.sh", "echo again\n")
        limited.repository.git("reset", "-q", "--hard", fixed)
        val skill = limited.commit("skills/x/SKILL.md", "Run all tests.\n")
        limited.repository.git("reset", "-q", "--hard", fixed)
        val tests = limited.commit("tests/app.bats", "@test \"app\" {\n  true\n}\n".repeat(3))

        val closed = limited.record(fixed, again, ReviewRecord.VERIFY, pass, named.id)
        val skillPass = limited.record(fixed, skill, ReviewRecord.VERIFY, pass, named.id)
        val longer = limited.record(fixed, tests, ReviewRecord.VERIFY, pass, named.id)

        assertThat(named.id).isNotNull()
        assertThat(closed.result.violations.map { it.message }).anyMatch { "src/app.sh" in it }
        assertThat(skillPass.result.violations.map { it.message }).anyMatch { "skills/x/SKILL.md" in it }
        assertThat(longer.result.violations.map { it.message }).singleElement().matches { " 12 " in it }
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
                added = mapOf("new-1" to "minor")
            )
        )
        val other = reviews.report("other", "F1 major src/app.sh:1 open", "F2 minor src/app.sh:1 open @new-1")
        val right = reviews.report("right", "F1 major src/app.sh:1 closed", "F2 minor src/app.sh:1 open @new-1")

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

        assertThat(unstated.result.violations.map { it.message }).anyMatch { "a verdict for F2" in it }
        assertThat(other.result.violations.map { it.message }).anyMatch { "other states than the verifier" in it }
    }

    @Test
    fun `compares the IDs and the severities of the new findings of a verification pass with those of the verifier`() {
        val base = reviews.head()
        val head = reviews.commit("src/app.sh", "echo two\n")
        val full = reviews.record(base, head, report = reviews.report("full", "F1 major src/app.sh:1 open"))
        val fix = reviews.commit("src/app.sh", "rm -rf /\n")
        val verifier = mapOf(Briefs.VERIFIER to "")
        val found = mapOf("new-1" to "critical")
        reviews.witness(
            "s-1",
            reviews.subagent("v1", verifier, reviews.run(head, fix), states = mapOf("F1" to "closed"), added = found)
        )
        val swapped = reviews.report("swapped", "F1 major src/app.sh:1 closed", "F2 minor src/app.sh:1 open @new-1")
        val unnamed = reviews.report("unnamed", "F1 major src/app.sh:1 closed", "F2 critical src/app.sh:1 open")
        val right = reviews.report("right", "F1 major src/app.sh:1 closed", "F2 critical src/app.sh:1 open @new-1")

        val minor = reviews.record(head, fix, ReviewRecord.VERIFY, swapped, full.id, session)
        val other = reviews.record(head, fix, ReviewRecord.VERIFY, unnamed, full.id, session)
        val recorded = reviews.record(head, fix, ReviewRecord.VERIFY, right, full.id, session)

        assertThat(minor.result.violations.map { it.message }).anyMatch { "F2" in it && "new-1 as critical" in it }
        assertThat(other.result.violations.map { it.message }).anyMatch { "new-1" in it }
        assertThat(stored(recorded.id).findings.map { "${it.id} ${it.severity} ${it.state}" })
            .containsExactly("F1 major closed", "F2 critical open")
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
        val recorder = Recorder(reviews.root, emptyMap())
        val agents =
            WitnessCheck.SESSIONS.flatMap { name ->
                listOf("s-1", "").map { Recorder(reviews.root, mapOf(name to it)) }
            }

        val refused = recorder.accept(pass.id!!, "F2", "the cost is too high")
        val short = recorder.accept(pass.id, "F1", "cost")
        val inSession = agents.map { it.accept(pass.id, "F2", "the maintainer takes the risk", maintainer = true) }
        val accepted = recorder.accept(pass.id, "F1", "too costly")
        val maintainer = recorder.accept(pass.id, "F2", "the maintainer takes the risk", maintainer = true)

        assertThat(listOf(refused) + inSession).allSatisfy { result ->
            assertThat(
                result.violations.single().message
            ).contains("F2").doesNotContain("--maintainer", "review-record")
        }
        assertThat(short.violations.single().message).contains("two words")
        assertThat(listOf(accepted, maintainer)).allSatisfy { assertThat(it.violations).isEmpty() }
        assertThat(accepted.notes.single()).doesNotContain("maintainer")
        assertThat(maintainer.notes.single()).contains("maintainer")
        assertThat(stored(pass.id).findings.map { listOf(it.id, it.blocks, it.maintainer, it.reason) })
            .containsExactly(
                listOf("F1", false, false, "too costly"),
                listOf("F2", false, true, "the maintainer takes the risk")
            )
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
                .first { it.startsWith("target: ") }
                .substringAfter(": ")
        val roles = mapOf(Briefs.REVIEWER to Reviews.ALL_AREAS, Briefs.DISPROVER to "")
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
        val roles = mapOf(Briefs.REVIEWER to Reviews.ALL_AREAS, Briefs.DISPROVER to "")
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

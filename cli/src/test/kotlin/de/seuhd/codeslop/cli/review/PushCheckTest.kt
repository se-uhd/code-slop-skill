package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.support.OutputRows
import de.seuhd.codeslop.cli.support.PUSH_CHECK_SECONDS
import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.support.words
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/**
 * `check-push` on pushes from a repository to a bare remote, with the lines that Git passes to the `pre-push` hook
 * (ADR 009).
 */
@Timeout(value = PUSH_CHECK_SECONDS, unit = TimeUnit.SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class PushCheckTest {
    @TempDir
    lateinit var work: Path

    private val reviews by lazy { Reviews(work) }
    private val git get() = reviews.repository
    private val remote by lazy { reviews.remote().also { git.git("push", "-q", "origin", "main") } }

    private fun push(
        local: String = reviews.head(),
        ref: String = "refs/heads/main"
    ): CheckResult {
        val old = git.git("ls-remote", remote.toString(), ref).substringBefore('\t').ifEmpty { ZERO }
        return PushCheck(reviews.root).check(listOf(PushCheck.Update(ref, local, ref, old)), remote.toString())
    }

    private fun CheckResult.messages(): List<String> = issues.map { it.message }

    private fun kinds(rows: List<String>): List<String> = OutputRows.kinds(rows.joinToString("\n"))

    private fun codeAndNotes(result: CheckResult): Pair<Int, List<Pair<String?, String>>> =
        result.exitCode to OutputRows.placesAndKinds(result.notes.joinToString("\n"))

    private fun check(
        other: Reviews,
        bare: Path,
        update: PushCheck.Update
    ): CheckResult = PushCheck(other.root).check(listOf(update), bare.toString())

    private fun pushed(
        name: String,
        config: String
    ): Pair<Reviews, Path> {
        val other = Reviews(work.resolve(name), config)
        val bare = other.remote()
        other.repository.git("push", "-q", "origin", "main")
        return other to bare
    }

    private fun connect(): String {
        check(remote.toFile().isDirectory)
        return reviews.head()
    }

    @Test
    fun `passes a push that a record covers, and names the record and its kind`() {
        val base = connect()
        val head = reviews.commit("src/app.sh", "echo two\n")
        val id = checkNotNull(reviews.record(base, head).id)

        val result = push()

        assertThat(codeAndNotes(result)).isEqualTo(COVERED)
        assertThat(result.notes.single()).contains(id.take(12), "(full)")
    }

    @Test
    fun `refuses a push without a record, and names the commit and the command of a short review`() {
        remote
        val head = reviews.commit("src/app.sh", "echo two\n", "feat: say two")

        val result = push()

        assertThat(result.exitCode).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(
            result.messages().single()
        ).contains(head.take(12), "feat: say two", "short", "review-diff")
    }

    @Test
    fun `refuses an open finding until a follow-up closes it`() {
        val base = connect()
        val head = reviews.commit("src/app.sh", "echo two\n")
        val full = reviews.record(base, head, report = reviews.report("full", "I1 major src/app.sh:1 open"))

        val open = push()
        val fix = reviews.commit("src/app.sh", "echo fixed\n")
        reviews.record(
            head,
            fix,
            ReviewRecord.FOLLOW_UP,
            reviews.report("pass", "I1 major src/app.sh:1 closed"),
            full.id
        )
        val closed = push()

        assertThat(open.messages()).anyMatch { "I1" in it && "review-rework ${full.id}" in it }
        assertThat(codeAndNotes(closed)).isEqualTo(COVERED)
    }

    @Test
    fun `refuses the tip of an open finding that a later record closes, and passes the tip of that record`() {
        val base = connect()
        val head = reviews.commit("src/app.sh", "echo $((1 / 0))\n")
        val full = reviews.record(base, head, report = reviews.report("full", "I1 major src/app.sh:1 open"))
        val fix = reviews.commit("src/app.sh", "echo 1\n")
        reviews.record(
            head,
            fix,
            ReviewRecord.FOLLOW_UP,
            reviews.report("pass", "I1 major src/app.sh:1 closed"),
            full.id
        )

        val alone = push(head)
        val both = push(fix)

        assertThat(alone.issues.map { it.path to it.kind }).containsExactly("refs/heads/main" to "open-issue")
        assertThat(alone.messages().single())
            .contains("I1", "review-rework ${full.id}", "short-lines = 100", "review-diff --previous ${full.id}")
        assertThat(codeAndNotes(both)).isEqualTo(COVERED)
    }

    @Test
    fun `refuses a tree with an open finding after a second review of the same range, and names the follow-up`() {
        val base = connect()
        val head = reviews.commit("src/app.sh", "echo $((1 / 0))\n")
        val full = reviews.record(base, head, report = reviews.report("full", "I1 major src/app.sh:1 open"))
        val second = reviews.record(base, head, ReviewRecord.SHORT, reviews.report("second"))

        val result = push(head)

        assertThat(second.id).isEqualTo("${full.id}-2")
        assertThat(result.messages())
            .anyMatch { "I1" in it && "review-rework ${full.id}" in it }
            .noneMatch { "$base.." in it }
    }

    @Test
    fun `keeps the open finding of a record for its own tree when a follow-up of it ends at another tree`() {
        val base = connect()
        val head = reviews.commit("src/app.sh", "echo $((1 / 0))\n")
        val full = reviews.record(base, head, report = reviews.report("full", "I1 major src/app.sh:1 open"))
        val fix = reviews.commit("src/app.sh", "echo 1\n")
        val pass = reviews.report("pass", "I1 major src/app.sh:1 closed")
        reviews.record(head, fix, ReviewRecord.FOLLOW_UP, pass, full.id)
        reviews.record(base, head, report = reviews.report("second"))

        val result = push(head)

        assertThat(result.messages()).anyMatch { "I1" in it && "review-rework ${full.id}" in it }
    }

    @Test
    fun `refuses a finding again that a later follow-up opens again`() {
        val base = connect()
        val head = reviews.commit("src/app.sh", "echo $((1 / 0))\n")
        val open = reviews.report("full", "I1 major src/app.sh:1 open", "I2 minor src/app.sh:1 open")
        val full = reviews.record(base, head, report = open)
        val fix = reviews.commit("src/app.sh", "echo 1\n")
        val pass = reviews.report("pass", "I1 major src/app.sh:1 closed", "I2 minor src/app.sh:1 open")
        val closed = reviews.record(head, fix, ReviewRecord.FOLLOW_UP, pass, full.id)
        val back = reviews.commit("src/app.sh", "echo $((1 / 0))\n")
        val reopened = reviews.report("again", "I1 major src/app.sh:1 open", "I2 minor src/app.sh:1 open")
        val again = reviews.record(fix, back, ReviewRecord.FOLLOW_UP, reopened, closed.id)

        val result = push(back)

        assertThat(again.id).isEqualTo("${full.id}-2")
        assertThat(result.messages()).anyMatch { "I1" in it && "review-rework ${again.id}" in it }
    }

    @Test
    fun `refuses a finding that a later follow-up opens again only at the head of that follow-up`() {
        val base = connect()
        val head = reviews.commit("src/app.sh", "echo $((1 / 0))\n")
        val full = reviews.record(base, head, report = reviews.report("full", "I1 major src/app.sh:1 open"))
        val fix = reviews.commit("src/app.sh", "echo 1\n")
        val closed = reviews.report("pass", "I1 major src/app.sh:1 closed")
        val pass = reviews.record(head, fix, ReviewRecord.FOLLOW_UP, closed, full.id)
        val back = reviews.commit("tests/app.bats", "@test \"app\" { true; }\n")
        val reopened = reviews.report("again", "I1 major src/app.sh:1 open")
        val again = reviews.record(fix, back, ReviewRecord.FOLLOW_UP, reopened, pass.id)

        assertThat(again.id).isEqualTo("${reviews.tree(base)}-${reviews.tree(back)}")
        assertThat(codeAndNotes(push(fix))).isEqualTo(COVERED)
        assertThat(push(back).messages()).anyMatch { "I1" in it && "review-rework ${again.id}" in it }
    }

    @Test
    fun `asks for a full review from the remote when each record of the tip starts after the remote`() {
        val base = connect()
        val commits = listOf(base) + (0 until 4).map { reviews.commit("src/m$it.sh", "echo $it\n".repeat(34)) }
        for (index in 0 until 4) reviews.record(commits[index], commits[index + 1], ReviewRecord.SHORT)

        val result = push()

        assertThat(result.issues.map { it.kind }).containsExactly("commit-without-review-record")
        assertThat(
            result.issues
                .single()
                .message
                .words()
        ).containsSubsequence("full", "136", "$base..${commits[4]}")
    }

    @Test
    fun `refuses a prefix of a reviewed range, which no record ends at`() {
        val base = connect()
        val first = reviews.commit("src/lib.sh", "echo lib\n")
        val head = reviews.commit("src/app.sh", "echo two\n")
        reviews.record(base, head, report = reviews.report("full", "I1 major src/app.sh:1 open"))

        val refused = push(first).issues.single()

        assertThat(refused.kind).isEqualTo("commit-without-review-record")
        assertThat(refused.message.words()).containsSubsequence("short", "1", "$base..$first")
        assertThat(push(head).messages()).anyMatch { "I1" in it }
    }

    @Test
    fun `passes a push by the record of its tip, also when an earlier commit adds a secret that the tip removes`() {
        val base = connect()
        reviews.record(base, reviews.commit("src/app.sh", "echo two\n"))
        git.git("reset", "-q", "--hard", base)
        reviews.commit("src/key.txt", "secret\n")
        git.git("rm", "-q", "src/key.txt")
        reviews.commit("src/app.sh", "echo two\n")

        val result = push()

        assertThat(git.git("rev-list", "--count", "$base..HEAD")).isEqualTo("2")
        assertThat(codeAndNotes(result)).isEqualTo(COVERED)
    }

    @Test
    fun `covers the commit of a reviewed working tree with its untracked file, and not with other content`() {
        val base = connect()
        git.write("src/app.sh", "echo two\n")
        git.write("src/new.sh", "echo new\n")
        reviews.record(base, "worktree")
        git.commit("feat: add the new script\n\n- Add the script")

        val reviewed = push()
        git.write("src/new.sh", "echo other\n")
        git.git("commit", "-q", "--amend", "--no-verify", "--no-edit", "-a")
        val changed = push()

        assertThat(codeAndNotes(reviewed)).isEqualTo(COVERED)
        assertThat(changed.messages().single()).contains(reviews.head().take(12))
    }

    @Test
    fun `refuses a commit with an open finding that a reviewed working tree matches with its untracked file`() {
        val base = connect()
        git.write("src/app.sh", "echo two\n")
        git.write("src/new.sh", "echo new\n")
        reviews.record(base, "worktree")
        git.commit("feat: add the new script\n\n- Add the script")
        val head = reviews.head()
        val report = reviews.report("open", "I1 major src/app.sh:1 open")
        val open = reviews.record(base, head, report = report)

        val result = push()

        assertThat(result.messages()).anyMatch { "I1" in it && "review-rework ${open.id}" in it }
    }

    @Test
    fun `asks for a review of a rebase onto the new commits of the remote, from the new base`() {
        val base = connect()
        git.git("switch", "-q", "-c", "feature")
        val head = reviews.commit("src/lib.sh", "echo lib\n")
        reviews.record(base, head)
        git.git("switch", "-q", "main")
        val upstream = reviews.commit("src/app.sh", "echo upstream\n")
        git.git("push", "-q", "origin", "main")
        git.git("switch", "-q", "feature")
        git.git("rebase", "-q", "main")

        val result = push()

        assertThat(result.issues.map { it.kind }).containsExactly("commit-without-review-record")
        assertThat(
            result.issues
                .single()
                .message
                .words()
        ).containsSubsequence("short", "1", "$upstream..${reviews.head()}")
    }

    @Test
    fun `covers two reviews in a row when the second names the first with --previous, and not without it`() {
        val base = connect()
        val middle = reviews.commit("src/lib.sh", "echo lib 1\n")
        val head = reviews.commit("src/app.sh", "echo two\n")
        val first = reviews.record(base, middle)
        reviews.record(middle, head)
        val apart = push()
        val next = reviews.record(middle, head, previous = first.id, report = reviews.report("next"))

        val result = push()

        assertThat(apart.issues.map { it.kind }).containsExactly("commit-without-review-record")
        assertThat(codeAndNotes(result)).isEqualTo(COVERED)
        assertThat(result.notes.single()).contains(RecordStore.short(checkNotNull(next.id)))
    }

    @Test
    fun `covers an amended commit of a reviewed working tree that replaces the commit of the remote`() {
        val base = connect()
        val first = reviews.commit("src/app.sh", "echo two\n")
        git.git("push", "-q", "origin", "main")
        git.write("src/app.sh", "echo three\n")
        reviews.record(first, "worktree")
        git.git("commit", "-q", "--amend", "--no-verify", "--no-edit", "-a")

        val result = push()

        assertThat(git.git("rev-parse", "HEAD^")).isEqualTo(base)
        assertThat(codeAndNotes(result)).isEqualTo(COVERED)
    }

    @Test
    fun `covers a squash and an empty commit, and asks for a review of a merge of the remote from the remote`() {
        val base = connect()
        git.git("switch", "-q", "-c", "feature")
        reviews.commit("src/lib.sh", "echo lib\n")
        val head = reviews.commit("src/lib.sh", "echo lib\necho more\n")
        reviews.record(base, head)
        git.git("reset", "-q", "--soft", base)
        git.commit("feat: add the library\n\n- Add the library")
        git.git("commit", "-q", "--allow-empty", "--no-verify", "-m", "chore: empty\n\n- Nothing")
        val squashed = push()
        git.git("switch", "-q", "main")
        val upstream = reviews.commit("src/app.sh", "echo upstream\n")
        git.git("push", "-q", "origin", "main")
        git.git("switch", "-q", "feature")
        git.git("merge", "-q", "--no-edit", "main")

        val merged = push()

        assertThat(codeAndNotes(squashed)).isEqualTo(COVERED)
        assertThat(
            merged.issues
                .single()
                .message
                .words()
        ).containsSubsequence("short", "2", "$upstream..${reviews.head()}")
    }

    @Test
    fun `checks the first push of a repository from the empty tree`() {
        val bare = reviews.remote()
        val head = reviews.commit("src/app.sh", "echo two\n")
        val update = PushCheck.Update("refs/heads/main", head, "refs/heads/main", ZERO)

        val before = PushCheck(reviews.root).check(listOf(update), bare.toString())
        reviews.record("empty", head)
        val after = PushCheck(reviews.root).check(listOf(update), bare.toString())

        assertThat(before.issues.map { it.path to it.kind })
            .containsExactly("refs/heads/main" to "commit-without-review-record")
        assertThat(codeAndNotes(after)).isEqualTo(COVERED)
    }

    @Test
    fun `checks the first push from the first pushed commit that has the review table`() {
        val plain = Reviews(work.resolve("first"), "[tests]\n")
        val bare = plain.remote()
        plain.commit("code-slop.toml", "[review]\nrequired = true\n")
        plain.commit("src/app.sh", "echo two\n")
        val head = plain.commit("code-slop.toml", "[review]\nrequired = false\n")

        val result = check(plain, bare, PushCheck.Update("refs/heads/main", head, "refs/heads/main", ZERO))

        assertThat(result.issues.map { it.path to it.kind })
            .containsExactly("refs/heads/main" to "commit-without-review-record")
        assertThat(result.messages().single()).contains(head.take(12))
    }

    @Test
    fun `passes two refs with one note when no configuration sets required, and with none when one sets it to false`() {
        val results =
            listOf("unset" to "[review]\nshort-lines = 50\n", "off" to "[review]\nrequired = false\n").map {
                val [other, bare] = pushed(it.first, it.second)
                val old = other.head()
                val head = other.commit("code-slop.toml", "[tests]\n")
                val main = PushCheck.Update("refs/heads/main", head, "refs/heads/main", old)
                val new = PushCheck.Update("refs/heads/new", head, "refs/heads/new", ZERO)
                codeAndNotes(PushCheck(other.root).check(listOf(main, new), bare.toString()))
            }

        assertThat(results).containsExactly(
            CheckResult.EXIT_CLEAN to listOf(null to "missing-setting"),
            CheckResult.EXIT_CLEAN to emptyList()
        )
    }

    @Test
    fun `notes a missing required for a first push, but not for a deletion or beside a default branch that sets it`() {
        val [other, bare] = pushed("default", "[tests]\n")
        val old = other.head()
        other.repository.git("push", "-q", "origin", "main:old")
        other.commit("code-slop.toml", "[review]\nrequired = false\n")
        other.repository.git("push", "-q", "origin", "main")
        val empty = Files.createDirectories(work.resolve("empty.git")).also(Repository::bare)
        val check = { remote: Path, update: PushCheck.Update -> codeAndNotes(check(other, remote, update)) }

        val first = check(empty, PushCheck.Update("refs/heads/old", old, "refs/heads/old", ZERO))
        val deletion = check(empty, PushCheck.Update("(delete)", ZERO, "refs/heads/old", old))
        val beside = check(bare, PushCheck.Update("refs/heads/old", other.head(), "refs/heads/old", old))

        assertThat(first).isEqualTo(CheckResult.EXIT_CLEAN to listOf(null to "missing-setting"))
        assertThat(listOf(deletion, beside)).containsOnly(CheckResult.EXIT_CLEAN to emptyList())
    }

    @Test
    fun `passes a new ref of a commit that the remote has, and the deletion of a ref that the clone lacks`() {
        val head = connect()

        val copy = push(head, "refs/heads/copy")
        val deletion =
            PushCheck(reviews.root).check(
                listOf(PushCheck.Update("(delete)", ZERO, "refs/heads/gone", "1".repeat(40))),
                remote.toString()
            )

        assertThat(listOf(copy, deletion)).allSatisfy {
            assertThat(it.issues).isEmpty()
            assertThat(it.failures).isEmpty()
        }
    }

    @Test
    fun `checks a new ref from the commits that the remote advertises, with the configuration of its default branch`() {
        val base = connect()
        git.git("switch", "-q", "-c", "feature")
        val head = reviews.commit("src/lib.sh", "echo lib\n")
        val update = PushCheck.Update("refs/heads/feature", head, "refs/heads/feature", ZERO)

        val before = PushCheck(reviews.root).check(listOf(update), remote.toString())
        reviews.record(base, head)
        val after = PushCheck(reviews.root).check(listOf(update), remote.toString())

        assertThat(before.messages().single()).contains("${head.take(12)} (", "$base..$head")
        assertThat(codeAndNotes(after))
            .isEqualTo(CheckResult.EXIT_CLEAN to listOf("refs/heads/feature" to "reviewed-push"))
    }

    @Test
    fun `reads the configuration of the commit of the remote, not of a pushed commit that changes it`() {
        remote
        reviews.commit("code-slop.toml", "[review]\nrequired = false\n")

        val off = push()
        val plain = Reviews(work.resolve("plain"), "[tests]\n")
        val bare = plain.remote()
        plain.repository.git("push", "-q", "origin", "main")
        plain.commit("code-slop.toml", "[review]\nrequired = true\n")
        val before = plain.repository.git("rev-parse", "HEAD^")
        val update = PushCheck.Update("refs/heads/main", plain.head(), "refs/heads/main", before)
        val on = PushCheck(plain.root).check(listOf(update), bare.toString())

        assertThat(off.issues.map { it.path to it.kind })
            .containsExactly("refs/heads/main" to "commit-without-review-record")
        assertThat(on.exitCode).isEqualTo(CheckResult.EXIT_CLEAN)
    }

    @Test
    fun `reads required from the default branch when an old ref of the remote has no review, and pushes past it`() {
        val legacy = Reviews(work.resolve("legacy"), "[tests]\n")
        val bare = legacy.remote()
        legacy.repository.git("push", "-q", "origin", "main", "main:legacy")
        val old = legacy.head()
        legacy.commit("code-slop.toml", "[review]\nrequired = true\n")
        legacy.repository.git("push", "-q", "origin", "main")
        val head = legacy.commit("src/app.sh", "echo unreviewed\n")
        val check = { ref: String, remote: String ->
            val update = PushCheck.Update("refs/heads/main", head, ref, remote)
            PushCheck(legacy.root).check(listOf(update), bare.toString())
        }

        val toLegacy = check("refs/heads/legacy", old)
        legacy.repository.git("push", "-q", "origin", "main:legacy")
        val toMain = check("refs/heads/main", legacy.repository.git("rev-parse", "HEAD^"))

        assertThat(toLegacy.messages().single()).contains(head.take(12))
        assertThat(toMain.messages().single()).contains(head.take(12))
    }

    @Test
    fun `stops a new ref when the clone lacks the commit of the default branch of the remote`() {
        val bare = remote
        val other = Repository(work.resolve("other"))
        other.git("fetch", "-q", bare.toString(), "main")
        other.git("reset", "-q", "--hard", "FETCH_HEAD")
        other.write("src/other.sh", "echo other\n")
        other.commit("feat: add the other script\n\n- Add it")
        other.git("push", "-q", bare.toString(), "HEAD:main")
        git.git("switch", "-q", "-c", "feature")
        val head = reviews.commit("src/evil.sh", "echo evil\n")

        val result =
            PushCheck(reviews.root).check(
                listOf(PushCheck.Update("refs/heads/feature", head, "refs/heads/feature", ZERO)),
                bare.toString()
            )

        assertThat(result.exitCode).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(OutputRows.placesAndKinds(result.failures.single()))
            .containsExactly("refs/heads/feature" to "missing-remote-commits")
        assertThat(result.failures.single()).contains(other.git("rev-parse", "HEAD").take(12), "git fetch")
    }

    @Test
    fun `takes the stricter rules of the ref and the default branch, such as the exempt paths that both tables hold`() {
        val strict = Reviews(work.resolve("stricter"), "[review]\nrequired = true\nexempt = [\"src/**\"]\n")
        val bare = strict.remote()
        strict.repository.git("push", "-q", "origin", "main", "main:legacy")
        val old = strict.head()
        strict.commit("code-slop.toml", "[review]\nrequired = true\n")
        strict.repository.git("push", "-q", "origin", "main")
        strict.repository.git("switch", "-q", "-c", "feature", old)
        val head = strict.commit("src/app.sh", "echo two\n")
        val update = PushCheck.Update("refs/heads/feature", head, "refs/heads/legacy", old)

        val result = PushCheck(strict.root).check(listOf(update), bare.toString())

        assertThat(result.messages().single()).contains(head.take(12))
    }

    @Test
    fun `leaves out the commits of a remote of review remotes, such as the upstream of a fork`() {
        val [fork, bare] = pushed("fork", "[review]\nrequired = true\nremotes = [\"upstream\"]\n")
        val old = fork.head()
        val upstream = Files.createDirectories(work.resolve("upstream.git"))
        Repository.bare(upstream)
        fork.repository.git("remote", "add", "upstream", upstream.toString())
        val head = fork.commit("src/app.sh", "echo upstream\n")
        fork.repository.git("push", "-q", "upstream", "main")

        val result = check(fork, bare, PushCheck.Update("refs/heads/main", head, "refs/heads/main", old))

        assertThat(result.exitCode).isEqualTo(CheckResult.EXIT_CLEAN)
    }

    @Test
    fun `fails when the commit of the remote has a review table with an invalid limit`() {
        val [broken, bare] = pushed("broken", "[review]\nrequired = true\nshort-lines = -1\n")
        val old = broken.head()
        val head = broken.commit("src/app.sh", "echo two\n")

        val result = check(broken, bare, PushCheck.Update("refs/heads/main", head, "refs/heads/main", old))

        assertThat(result.exitCode).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(kinds(result.failures)).containsExactly("invalid-setting")
        assertThat(result.failures.single()).contains(old.take(12), "short-lines")
    }

    @Test
    fun `fails when the configuration of the commit of the remote is not TOML, and names the commit`() {
        val [broken, bare] = pushed("broken", "[review\nrequired = true\n")
        val old = broken.head()
        val head = broken.commit("src/app.sh", "echo two\n")

        val result = check(broken, bare, PushCheck.Update("refs/heads/main", head, "refs/heads/main", old))

        assertThat(result.exitCode).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(kinds(result.failures)).containsExactly("invalid-configuration")
        assertThat(result.failures.single()).contains(old.take(12))
    }

    @Test
    fun `fails when Git cannot read the configuration of the commit of the remote, and names the commit`() {
        val base = connect()
        val clone =
            reviews.partialClone(work.resolve("clone"), work.resolve("fetched")) {
                reviews.commit("code-slop.toml", "[review]\nrequired = true\nshort-lines = 50\n")
                git.git("push", "-q", "origin", "main")
            }
        val update = PushCheck.Update("refs/heads/main", base, "refs/heads/main", reviews.head())

        val result = PushCheck(clone).check(listOf(update), remote.toString())

        assertThat(result.exitCode).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(kinds(result.failures)).containsExactly("unreadable-configuration-file")
        assertThat(result.failures.single()).contains(reviews.head().take(12), "git fetch")
    }

    @Test
    fun `ignores a record whose report changed after it was written, and names the record in a note`() {
        val base = connect()
        val id = checkNotNull(reviews.record(base, reviews.commit("src/app.sh", "echo two\n")).id)
        Files.writeString(reviews.root.resolve(".git/code-slop/reviews/$id/report.md"), "# Edited\n")

        val result = push()

        assertThat(result.issues.map { it.path to it.kind })
            .containsExactly("refs/heads/main" to "commit-without-review-record")
        assertThat(codeAndNotes(result))
            .isEqualTo(CheckResult.EXIT_ISSUES to listOf(null to "invalid-review-record"))
        assertThat(result.notes.single()).contains(RecordStore.short(id))
    }

    @Test
    fun `asks for a short review below short-lines lines since the parent of the run, and a full one from there`() {
        remote
        val big = reviews.commit("src/big.sh", "echo big\n".repeat(120))
        git.git("push", "-q", "origin", "main")
        val below = reviews.commit("src/below.sh", "echo below\n".repeat(99))
        val short = push()
        git.git("push", "-q", "origin", "main")
        val at = reviews.commit("src/at.sh", "echo at\n".repeat(100))
        val full = push()

        assertThat(short.messages().single().words()).containsSubsequence("short", "99", "$big..$below")
        assertThat(full.messages().single().words()).containsSubsequence("full", "100", "$below..$at")
    }

    @Test
    fun `refuses a push of the refs of the records, and names a commit of the remote that the clone lacks`() {
        remote
        val head = reviews.commit("src/app.sh", "echo two\n")
        val check = PushCheck(reviews.root)

        val refs =
            check.check(
                listOf(PushCheck.Update("refs/code-slop/reviews/x", head, "refs/code-slop/reviews/x", ZERO)),
                remote.toString()
            )
        val unknown =
            check.check(
                listOf(PushCheck.Update("refs/heads/main", head, "refs/heads/main", "1".repeat(40))),
                remote.toString()
            )

        assertThat(refs.issues.map { it.path to it.kind })
            .containsExactly("refs/code-slop/reviews/x" to "push-of-code-slop-refs")
        assertThat(OutputRows.placesAndKinds(unknown.failures.single()))
            .containsExactly("refs/heads/main" to "missing-remote-commits")
        assertThat(unknown.failures.single()).contains("git fetch")
    }

    private companion object {
        val COVERED = CheckResult.EXIT_CLEAN to listOf("refs/heads/main" to "reviewed-push")
        val ZERO = "0".repeat(40)
    }
}

package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.support.Repository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

/**
 * `check-review` on pushes from a repository to a bare remote, with the lines that Git passes to the `pre-push` hook
 * (ADR 016). The reviews are unwitnessed, because the witness has its own tests.
 */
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

    private fun CheckResult.messages(): List<String> = violations.map { it.message }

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
    fun `passes a push that a record covers, and names the record and its cost`() {
        val base = connect()
        val head = reviews.commit("src/app.sh", "echo two\n")
        val id = checkNotNull(reviews.record(base, head).id)

        val result = push()

        assertThat(result.violations).isEmpty()
        assertThat(result.notes.single()).contains(id.take(12), "unwitnessed")
    }

    @Test
    fun `refuses a push without a record, and names the commit and the command of a short review`() {
        remote
        val head = reviews.commit("src/app.sh", "echo two\n", "feat: say two")

        val result = push()

        assertThat(result.exitCode).isEqualTo(CheckResult.EXIT_VIOLATIONS)
        assertThat(
            result.messages().single()
        ).contains(head.take(12), "feat: say two", "short", "adversarial-review-diff")
    }

    @Test
    fun `refuses an open finding until a verification pass closes it`() {
        val base = connect()
        val head = reviews.commit("src/app.sh", "echo two\n")
        val full = reviews.record(base, head, report = reviews.report("full", "F1 major src/app.sh:1 open"))

        val open = push()
        val fix = reviews.commit("src/app.sh", "echo fixed\n")
        reviews.record(head, fix, ReviewRecord.VERIFY, reviews.report("pass", "F1 major src/app.sh:1 closed"), full.id)
        val closed = push()

        assertThat(open.messages()).anyMatch { "F1" in it && "--previous ${full.id}" in it }
        assertThat(closed.violations).isEmpty()
    }

    @Test
    fun `refuses the commit of a closed finding without the commit of its fix, and passes both together`() {
        val base = connect()
        val head = reviews.commit("src/app.sh", "echo $((1 / 0))\n")
        val full = reviews.record(base, head, report = reviews.report("full", "F1 major src/app.sh:1 open"))
        val fix = reviews.commit("src/app.sh", "echo 1\n")
        reviews.record(head, fix, ReviewRecord.VERIFY, reviews.report("pass", "F1 major src/app.sh:1 closed"), full.id)

        val alone = push(head)
        val both = push(fix)

        assertThat(alone.messages().single()).contains(head.take(12), "F1", fix.take(12))
        assertThat(both.violations).isEmpty()
    }

    @Test
    fun `keeps a tree with an open finding uncovered for a second review of the same range, and names the pass`() {
        val base = connect()
        val head = reviews.commit("src/app.sh", "echo $((1 / 0))\n")
        val full = reviews.record(base, head, report = reviews.report("full", "F1 major src/app.sh:1 open"))
        val second = reviews.record(base, head, ReviewRecord.SHORT, reviews.report("second"), run = "20261205T110000Z")

        val result = push(head)

        assertThat(second.id).isNotNull()
        assertThat(result.messages())
            .anyMatch { "F1" in it && "--previous ${full.id}" in it }
            .noneMatch { "$base.." in it }
    }

    @Test
    fun `blocks a finding again that a later verification pass opens again`() {
        val base = connect()
        val head = reviews.commit("src/app.sh", "echo $((1 / 0))\n")
        val open = reviews.report("full", "F1 major src/app.sh:1 open", "F2 minor src/app.sh:1 open")
        val full = reviews.record(base, head, report = open)
        val fix = reviews.commit("src/app.sh", "echo 1\n")
        val pass = reviews.report("pass", "F1 major src/app.sh:1 closed", "F2 minor src/app.sh:1 open")
        val closed = reviews.record(head, fix, ReviewRecord.VERIFY, pass, full.id)
        val back = reviews.commit("src/app.sh", "echo $((1 / 0))\n")
        val reopened = reviews.report("again", "F1 major src/app.sh:1 open", "F2 minor src/app.sh:1 open")
        val again = reviews.record(fix, back, ReviewRecord.VERIFY, reopened, closed.id)

        val result = push(back)

        assertThat(again.id).isNotNull()
        assertThat(result.messages()).anyMatch { "F1" in it && "--previous ${again.id}" in it }
    }

    @Test
    fun `covers the commit of a closed finding only when the push holds the head of the record that closed it`() {
        val base = connect()
        val head = reviews.commit("src/app.sh", "echo $((1 / 0))\n")
        val full = reviews.record(base, head, report = reviews.report("full", "F1 major src/app.sh:1 open"))
        val fix = reviews.commit("src/app.sh", "echo 1\n")
        reviews.record(head, fix, ReviewRecord.VERIFY, reviews.report("pass", "F1 major src/app.sh:1 closed"), full.id)
        git.git("reset", "-q", "--hard", base)
        val squash = reviews.commit("src/other.sh", "echo other\n")
        reviews.record(base, squash)
        git.git("reset", "-q", "--hard", head)
        git.write("src/app.sh", "echo one\n")
        val tip = reviews.commit("src/other.sh", "echo other\n")

        val result = push(tip)

        assertThat(reviews.tree(tip)).isEqualTo(reviews.tree(squash))
        assertThat(result.messages().single()).contains(head.take(12), fix.take(12)).doesNotContain("${tip.take(12)} (")
        assertThat(Regex(Regex.escape(fix.take(12))).findAll(result.messages().single()).count()).isEqualTo(1)
    }

    @Test
    fun `keeps a tree with an open finding of a second review uncovered beside a closed finding of the first`() {
        val base = connect()
        val head = reviews.commit("src/app.sh", "echo $((1 / 0))\n")
        val full = reviews.record(base, head, report = reviews.report("full", "F1 major src/app.sh:1 open"))
        val fix = reviews.commit("src/app.sh", "echo 1\n")
        reviews.record(head, fix, ReviewRecord.VERIFY, reviews.report("pass", "F1 major src/app.sh:1 closed"), full.id)
        val report = reviews.report("second", "F2 minor src/app.sh:1 open")
        val second = reviews.record(base, head, report = report, run = "20261205T110000Z")

        val result = push(fix)

        assertThat(second.id).isNotNull()
        assertThat(result.messages()).anyMatch { "F2" in it && "--previous ${second.id}" in it }
    }

    @Test
    fun `blocks a finding that a later pass opens again only from the commits of that pass`() {
        val base = connect()
        val head = reviews.commit("src/app.sh", "echo $((1 / 0))\n")
        val full = reviews.record(base, head, report = reviews.report("full", "F1 major src/app.sh:1 open"))
        val fix = reviews.commit("src/app.sh", "echo 1\n")
        val closed = reviews.report("pass", "F1 major src/app.sh:1 closed")
        val pass = reviews.record(head, fix, ReviewRecord.VERIFY, closed, full.id)
        val back = reviews.commit("tests/app.bats", "@test \"app\" { true; }\n")
        val reopened = reviews.report("again", "F1 major src/app.sh:1 open")
        val again = reviews.record(fix, back, ReviewRecord.VERIFY, reopened, pass.id)

        assertThat(again.id).isNotNull()
        assertThat(push(fix).violations).isEmpty()
        assertThat(push(back).messages()).anyMatch { "F1" in it && "--previous ${again.id}" in it }
    }

    @Test
    fun `refuses short reviews whose chain has short-lines or more lines, also when they were written backwards`() {
        val base = connect()
        val commits = listOf(base) + (0 until 4).map { reviews.commit("src/m$it.sh", "echo $it\n".repeat(10)) }
        for (index in 3 downTo 0) reviews.record(commits[index], commits[index + 1], ReviewRecord.SHORT)

        val result = push()

        assertThat(result.messages().single()).contains(commits[3].take(12), commits[4].take(12), "full review")
        assertThat(result.notes).anyMatch { "short-lines" in it }
    }

    @Test
    fun `covers a prefix of a reviewed range up to the commit of an open finding`() {
        val base = connect()
        val first = reviews.commit("src/lib.sh", "echo lib\n")
        val head = reviews.commit("src/app.sh", "echo two\n")
        reviews.record(base, head, report = reviews.report("full", "F1 major src/app.sh:1 open"))

        assertThat(push(first).violations).isEmpty()
        assertThat(push(head).messages()).anyMatch { "F1" in it }
    }

    @Test
    fun `refuses a commit with a tree that no review saw, such as a secret that a rebase adds and removes`() {
        val base = connect()
        reviews.record(base, reviews.commit("src/app.sh", "echo two\n"))
        git.git("reset", "-q", "--hard", base)
        val secret = reviews.commit("src/key.txt", "secret\n")
        git.git("rm", "-q", "src/key.txt")
        reviews.commit("src/app.sh", "echo two\n")

        val result = push()

        assertThat(result.messages().single()).contains(secret.take(12)).doesNotContain(reviews.head().take(12))
    }

    @Test
    fun `covers the commit of a reviewed working tree with its untracked file, and not with other content`() {
        val base = connect()
        git.write("src/app.sh", "echo two\n")
        git.write("src/new.sh", "echo new\n")
        reviews.record(base, ReviewRange.WORKTREE)
        git.commit("feat: add the new script\n\n- Add the script")

        val reviewed = push()
        git.write("src/new.sh", "echo other\n")
        git.git("commit", "-q", "--amend", "--no-verify", "--no-edit", "-a")
        val changed = push()

        assertThat(reviewed.violations).isEmpty()
        assertThat(changed.messages().single()).contains(reviews.head().take(12))
    }

    @Test
    fun `keeps a commit with an open finding uncovered that a reviewed working tree matches with its untracked file`() {
        val base = connect()
        git.write("src/app.sh", "echo two\n")
        git.write("src/new.sh", "echo new\n")
        reviews.record(base, ReviewRange.WORKTREE)
        git.commit("feat: add the new script\n\n- Add the script")
        val head = reviews.head()
        val report = reviews.report("open", "F1 major src/app.sh:1 open")
        val open = reviews.record(base, head, report = report, run = "20261205T110000Z")

        val result = push()

        assertThat(result.messages()).anyMatch { "F1" in it && "--previous ${open.id}" in it }
    }

    @Test
    fun `covers a rebase onto the new commits of the remote and names the new base`() {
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

        assertThat(result.violations).isEmpty()
        assertThat(result.notes).anyMatch { "rebased onto ${upstream.take(12)}" in it }
    }

    @Test
    fun `covers a rebase of the commit of a closed finding together with the commit of its fix`() {
        val base = connect()
        git.git("switch", "-q", "-c", "feature")
        val head = reviews.commit("src/app.sh", "echo $((1 / 0))\n")
        val full = reviews.record(base, head, report = reviews.report("full", "F1 major src/app.sh:1 open"))
        val fix = reviews.commit("src/app.sh", "echo 1\n")
        reviews.record(head, fix, ReviewRecord.VERIFY, reviews.report("pass", "F1 major src/app.sh:1 closed"), full.id)
        git.git("switch", "-q", "main")
        val upstream = reviews.commit("src/up.sh", "echo up\n")
        git.git("push", "-q", "origin", "main")
        git.git("switch", "-q", "feature")
        git.git("rebase", "-q", "main")

        val result = push()

        assertThat(result.violations).isEmpty()
        assertThat(result.notes).anyMatch { "rebased onto ${upstream.take(12)}" in it }
    }

    @Test
    fun `covers two reviews in a row without a rebase, also when the store lists the later review first`() {
        val base = connect()
        val middle = reviews.commit("src/lib.sh", "echo lib 1\n")
        reviews.commit("src/app.sh", "echo two\n")
        reviews.record(base, middle)
        reviews.record(middle, reviews.head())

        val result = push()

        assertThat(reviews.tree(middle)).isLessThan(reviews.tree(base))
        assertThat(result.violations).isEmpty()
        assertThat(result.notes).hasSize(2).noneMatch { "rebased" in it }
    }

    @Test
    fun `covers an amended commit of a reviewed working tree that replaces the commit of the remote`() {
        val base = connect()
        val first = reviews.commit("src/app.sh", "echo two\n")
        git.git("push", "-q", "origin", "main")
        git.write("src/app.sh", "echo three\n")
        reviews.record(first, ReviewRange.WORKTREE)
        git.git("commit", "-q", "--amend", "--no-verify", "--no-edit", "-a")

        val result = push()

        assertThat(git.git("rev-parse", "HEAD^")).isEqualTo(base)
        assertThat(result.violations).isEmpty()
    }

    @Test
    fun `covers a merge of the remote into a reviewed branch, an empty commit, and a squash`() {
        val base = connect()
        git.git("switch", "-q", "-c", "feature")
        reviews.commit("src/lib.sh", "echo lib\n")
        val head = reviews.commit("src/lib.sh", "echo lib\necho more\n")
        reviews.record(base, head)
        git.git("reset", "-q", "--soft", base)
        git.commit("feat: add the library\n\n- Add the library")
        git.git("commit", "-q", "--allow-empty", "--no-verify", "-m", "chore: empty\n\n- Nothing")
        git.git("switch", "-q", "main")
        reviews.commit("src/app.sh", "echo upstream\n")
        git.git("push", "-q", "origin", "main")
        git.git("switch", "-q", "feature")
        git.git("merge", "-q", "--no-edit", "main")

        assertThat(push().violations).isEmpty()
    }

    @Test
    fun `checks the first push of a repository from the empty tree`() {
        val bare = reviews.remote()
        val head = reviews.commit("src/app.sh", "echo two\n")
        val update = PushCheck.Update("refs/heads/main", head, "refs/heads/main", ZERO)

        val before = PushCheck(reviews.root).check(listOf(update), bare.toString())
        reviews.record(ReviewRange.EMPTY, head)
        val after = PushCheck(reviews.root).check(listOf(update), bare.toString())

        assertThat(before.violations).hasSize(1)
        assertThat(after.violations).isEmpty()
    }

    @Test
    fun `checks the first push from the first pushed commit that has the review table`() {
        val plain = Reviews(work.resolve("first"), "[commit]\n")
        val bare = plain.remote()
        plain.commit("code-slop.toml", "[review]\nrequired = true\n")
        val head = plain.commit("src/app.sh", "echo two\n")

        val result = check(plain, bare, PushCheck.Update("refs/heads/main", head, "refs/heads/main", ZERO))

        assertThat(result.messages().single()).contains(head.take(12))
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
            assertThat(it.violations).isEmpty()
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

        assertThat(before.messages().single()).contains("${head.take(12)} (").doesNotContain("${base.take(12)} (")
        assertThat(after.violations).isEmpty()
    }

    @Test
    fun `reads the configuration of the commit of the remote, not of a pushed commit that changes it`() {
        remote
        reviews.commit("code-slop.toml", "[review]\nrequired = false\n")

        val off = push()
        val plain = Reviews(work.resolve("plain"), "[commit]\n")
        val bare = plain.remote()
        plain.repository.git("push", "-q", "origin", "main")
        plain.commit("code-slop.toml", "[review]\nrequired = true\n")
        val before = plain.repository.git("rev-parse", "HEAD^")
        val update = PushCheck.Update("refs/heads/main", plain.head(), "refs/heads/main", before)
        val on = PushCheck(plain.root).check(listOf(update), bare.toString())

        assertThat(off.messages()).hasSize(1)
        assertThat(on.violations).isEmpty()
    }

    @Test
    fun `reads required from the default branch when an old ref of the remote has no review, and pushes past it`() {
        val legacy = Reviews(work.resolve("legacy"), "[commit]\n")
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
        assertThat(result.failures.single()).contains(other.git("rev-parse", "HEAD").take(12), "git fetch")
    }

    @Test
    fun `takes the stricter rules of the ref and the default branch, such as witnessed = true of the default branch`() {
        val strict = Reviews(work.resolve("stricter"))
        val bare = strict.remote()
        strict.repository.git("push", "-q", "origin", "main", "main:legacy")
        val old = strict.head()
        strict.commit("code-slop.toml", "[review]\nrequired = true\nwitnessed = true\n")
        strict.repository.git("push", "-q", "origin", "main")
        strict.repository.git("switch", "-q", "-c", "feature", old)
        val head = strict.commit("src/app.sh", "echo two\n")
        strict.record(old, head)
        val update = PushCheck.Update("refs/heads/feature", head, "refs/heads/legacy", old)

        val result = PushCheck(strict.root).check(listOf(update), bare.toString())

        assertThat(result.messages().single()).contains(head.take(12))
    }

    @Test
    fun `leaves out unwitnessed records with witnessed = true at the commit of the remote`() {
        val strict = Reviews(work.resolve("strict"), "[review]\nrequired = true\nwitnessed = true\n")
        val bare = strict.remote()
        strict.repository.git("push", "-q", "origin", "main")
        val base = strict.head()
        val head = strict.commit("src/app.sh", "echo two\n")
        strict.commit("code-slop.toml", "[review]\nrequired = true\n")
        strict.record(base, head)
        strict.repository.git("reset", "-q", "--hard", head)
        val update = PushCheck.Update("refs/heads/main", head, "refs/heads/main", base)

        val result = PushCheck(strict.root).check(listOf(update), bare.toString())

        assertThat(result.messages().single()).contains(head.take(12))
    }

    @Test
    fun `passes a change that the exemptions of the configuration cover line by line, and refuses another line`() {
        val exempt =
            Reviews(
                work.resolve("exempt"),
                "[review]\nrequired = true\nexempt = [{ path = \"gradle.properties\", lines = \"^version=\" }]\n"
            )
        exempt.commit("gradle.properties", "version=1\nthreshold=90\n")
        val bare = exempt.remote()
        exempt.repository.git("push", "-q", "origin", "main")
        val old = exempt.head()
        exempt.commit("gradle.properties", "version=2\nthreshold=90\n")
        val version =
            PushCheck(
                exempt.root
            ).check(listOf(PushCheck.Update("refs/heads/main", exempt.head(), "refs/heads/main", old)), bare.toString())
        exempt.commit("gradle.properties", "version=2\nthreshold=80\n")
        val threshold =
            PushCheck(
                exempt.root
            ).check(listOf(PushCheck.Update("refs/heads/main", exempt.head(), "refs/heads/main", old)), bare.toString())

        assertThat(version.violations).isEmpty()
        assertThat(threshold.messages().single()).contains(exempt.head().take(12))
    }

    @Test
    fun `covers a merge of the remote whose own change is exempt from any reached parent, not only the first`() {
        val exempt =
            Reviews(
                work.resolve("merge"),
                "[review]\nrequired = true\nexempt = [{ path = \"gradle.properties\", lines = \"^version=\" }]\n"
            )
        val base = exempt.commit("gradle.properties", "version=1\n")
        val bare = exempt.remote()
        exempt.repository.git("push", "-q", "origin", "main")
        exempt.repository.git("switch", "-q", "-c", "feature")
        val feature = exempt.commit("src/lib.sh", "echo lib\n")
        exempt.record(base, feature)
        exempt.repository.git("switch", "-q", "main")
        val upstream = exempt.commit("gradle.properties", "version=2\n")
        exempt.repository.git("push", "-q", "origin", "main")
        exempt.repository.git("merge", "-q", "--no-ff", "--no-commit", "feature")
        val merge = exempt.commit("gradle.properties", "version=3\n", "chore: merge the feature")
        val update = PushCheck.Update("refs/heads/main", merge, "refs/heads/main", upstream)

        val result = PushCheck(exempt.root).check(listOf(update), bare.toString())

        assertThat(exempt.repository.git("rev-list", "--parents", "-n", "1", merge).split(' ')).hasSize(3)
        assertThat(result.violations).isEmpty()
    }

    @Test
    fun `covers a review that starts at an exempt change of the push, and does not name a rebase`() {
        val config = "[review]\nrequired = true\nexempt = [{ path = \"gradle.properties\", lines = \"^version=\" }]\n"
        val (exempt, bare) = pushed("start", config)
        val old = exempt.head()
        val version = exempt.commit("gradle.properties", "version=2\n")
        val head = exempt.commit("src/app.sh", "echo two\n")
        exempt.record(version, head)

        val result = check(exempt, bare, PushCheck.Update("refs/heads/main", head, "refs/heads/main", old))

        assertThat(result.violations).isEmpty()
        assertThat(result.notes).noneMatch { "rebased" in it }
    }

    @Test
    fun `leaves out the commits of a remote of review remotes, such as the upstream of a fork`() {
        val (fork, bare) = pushed("fork", "[review]\nrequired = true\nremotes = [\"upstream\"]\n")
        val old = fork.head()
        val upstream = Files.createDirectories(work.resolve("upstream.git"))
        Repository.bare(upstream)
        fork.repository.git("remote", "add", "upstream", upstream.toString())
        val head = fork.commit("src/app.sh", "echo upstream\n")
        fork.repository.git("push", "-q", "upstream", "main")

        val result = check(fork, bare, PushCheck.Update("refs/heads/main", head, "refs/heads/main", old))

        assertThat(result.violations).isEmpty()
    }

    @Test
    fun `fails when the commit of the remote has a review table with an invalid limit`() {
        val (broken, bare) = pushed("broken", "[review]\nrequired = true\nshort-lines = -1\n")
        val old = broken.head()
        val head = broken.commit("src/app.sh", "echo two\n")

        val result = check(broken, bare, PushCheck.Update("refs/heads/main", head, "refs/heads/main", old))

        assertThat(result.exitCode).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(result.failures.single()).contains(old.take(12), "short-lines")
    }

    @Test
    fun `fails when the configuration of the commit of the remote is not TOML, and names the commit`() {
        val (broken, bare) = pushed("broken", "[review\nrequired = true\n")
        val old = broken.head()
        val head = broken.commit("src/app.sh", "echo two\n")

        val result = check(broken, bare, PushCheck.Update("refs/heads/main", head, "refs/heads/main", old))

        assertThat(result.exitCode).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(result.failures.single()).contains(old.take(12))
    }

    @Test
    fun `fails for a hook where the clone cannot read the configuration of the remote commit, without a fetch`() {
        val (early, _) = pushed("early", "[review]\nrequired = false\n")
        val fetched = work.resolve("fetched")
        val clone =
            early.partialClone(work.resolve("clone"), fetched) {
                early.commit("code-slop.toml", "[review]\nrequired = true\n")
                early.repository.git("push", "-q", "origin", "main")
            }
        val remote = early.head()
        val update = PushCheck.Update("refs/heads/main", remote, "refs/heads/main", remote)

        val result = PushCheck(clone, local = true).check(update, mapOf("refs/heads/main" to remote), "origin")

        assertThat(result.failures.single()).contains(remote.take(12), "git fetch")
        assertThat(fetched).doesNotExist()
    }

    @Test
    fun `reads the commits of a remote of review remotes from refs-remotes for a hook, without a read of the remote`() {
        val (fork, bare) = pushed("fork", "[review]\nrequired = true\nremotes = [\"upstream\"]\n")
        val old = fork.head()
        val upstream = Files.createDirectories(work.resolve("upstream.git"))
        Repository.bare(upstream)
        fork.repository.git("remote", "add", "upstream", upstream.toString())
        val head = fork.commit("src/app.sh", "echo upstream\n")
        fork.repository.git("push", "-q", "upstream", "main")
        Files.move(upstream, work.resolve("away.git"))
        Files.move(bare, work.resolve("gone.git"))
        val update = PushCheck.Update("refs/heads/main", head, "refs/heads/main", old)

        val result = PushCheck(fork.root, local = true).check(update, mapOf("refs/heads/main" to old), "origin")

        assertThat(result.violations).isEmpty()
        assertThat(result.failures).isEmpty()
    }

    @Test
    fun `asks for a short review below short-lines lines since the parent of the run, and a full one from there`() {
        remote
        val big = reviews.commit("src/big.sh", "echo big\n".repeat(40))
        git.git("push", "-q", "origin", "main")
        val below = reviews.commit("src/below.sh", "echo below\n".repeat(29))
        val short = push()
        git.git("push", "-q", "origin", "main")
        val at = reviews.commit("src/at.sh", "echo at\n".repeat(30))
        val full = push()

        assertThat(short.messages().single()).contains("short review", "$big..$below")
        assertThat(full.messages().single()).contains("full review", "$below..$at")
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

        assertThat(refs.messages().single()).contains("refs/code-slop/")
        assertThat(unknown.failures.single()).contains("git fetch")
    }

    private companion object {
        val ZERO = "0".repeat(40)
    }
}

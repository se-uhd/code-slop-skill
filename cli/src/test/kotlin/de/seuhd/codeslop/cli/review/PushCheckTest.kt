package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.check.CheckResult
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/**
 * The command `check-review` on the pushes of a repository with a bare remote, with the lines that Git gives the hook
 * `pre-push` (ADR 016). The reviews are unwitnessed, since the witness has tests of its own.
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
        assertThat(unknown.notes).anyMatch { "git fetch" in it }
    }

    private companion object {
        val ZERO = "0".repeat(40)
    }
}

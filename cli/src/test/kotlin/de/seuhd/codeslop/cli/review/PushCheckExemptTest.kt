package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.support.PUSH_CHECK_SECONDS
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/**
 * The exempt changes of `check-push` (ADR 027): a push passes without a record when the change from a tree of the
 * remote to the tip holds only changes that `[review] exempt` covers, but not to a tree with an open finding.
 */
@Timeout(value = PUSH_CHECK_SECONDS, unit = TimeUnit.SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class PushCheckExemptTest {
    @TempDir
    lateinit var work: Path

    private fun pushed(name: String): Pair<Reviews, Path> {
        val other = Reviews(work.resolve(name), CONFIG)
        val bare = other.remote()
        other.repository.git("push", "-q", "origin", "main")
        return other to bare
    }

    private fun check(
        other: Reviews,
        bare: Path,
        update: PushCheck.Update
    ): CheckResult = PushCheck(other.root).check(listOf(update), bare.toString())

    @Test
    fun `passes a change that the exempt paths of the configuration cover line by line, and refuses another line`() {
        val exempt = Reviews(work.resolve("exempt"), CONFIG)
        exempt.commit("gradle.properties", "version=1\nthreshold=90\n")
        val bare = exempt.remote()
        exempt.repository.git("push", "-q", "origin", "main")
        val old = exempt.head()
        exempt.commit("gradle.properties", "version=2\nthreshold=90\n")
        val version = check(exempt, bare, PushCheck.Update(REF, exempt.head(), REF, old))
        exempt.commit("gradle.properties", "version=2\nthreshold=80\n")
        val threshold = check(exempt, bare, PushCheck.Update(REF, exempt.head(), REF, old))

        assertThat(version.exitCode).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(threshold.issues.single().message).contains(exempt.head().take(12))
    }

    @Test
    fun `passes an exempt change from the parent of a merge of the remote, and refuses a merge of other work`() {
        val [exempt, bare] = pushed("merge")
        val start = exempt.head()
        exempt.repository.git("switch", "-q", "-c", "feature")
        exempt.commit("src/lib.sh", "echo lib\n")
        exempt.repository.git("switch", "-q", "-c", "version", start)
        val version = exempt.commit("gradle.properties", "version=2\n")
        exempt.repository.git("switch", "-q", "main")
        val upstream = exempt.commit("src/up.sh", "echo up\n")
        exempt.repository.git("push", "-q", "origin", "main")
        exempt.repository.git("switch", "-q", "version")
        exempt.repository.git("merge", "-q", "--no-edit", "main")
        val merged = exempt.head()
        exempt.repository.git("merge", "-q", "--no-edit", "feature")

        val bump = check(exempt, bare, PushCheck.Update(REF, merged, REF, upstream))
        val feature = check(exempt, bare, PushCheck.Update(REF, exempt.head(), REF, upstream))

        assertThat(exempt.repository.git("rev-parse", "$merged^")).isEqualTo(version)
        assertThat(bump.exitCode).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(feature.issues.map { it.path to it.kind }).containsExactly(REF to "commit-without-review-record")
    }

    @Test
    fun `refuses an exempt change that gives the tree of a record with an open finding`() {
        val exempt = Reviews(work.resolve("open"), CONFIG)
        val base = exempt.commit("gradle.properties", "version=1\n")
        val bare = exempt.remote()
        exempt.repository.git("push", "-q", "origin", "main")
        exempt.repository.write("gradle.properties", "version=2\n")
        val defect = exempt.commit("src/app.sh", "echo $((1 / 0))\n")
        exempt.record(base, defect, report = exempt.report("full", "I1 major src/app.sh:1 open"))
        exempt.repository.git("switch", "-q", "-c", "other", base)
        val app = exempt.commit("src/app.sh", "echo $((1 / 0))\n")
        exempt.repository.git("push", "-q", "origin", "other:main")
        val version = exempt.commit("gradle.properties", "version=2\n")

        val result = check(exempt, bare, PushCheck.Update(REF, version, REF, app))

        assertThat(exempt.tree(version)).isEqualTo(exempt.tree(defect))
        assertThat(result.issues.map { it.path to it.kind }).containsExactly(REF to "open-issue")
    }

    private companion object {
        const val REF = "refs/heads/main"
        const val CONFIG =
            "[review]\nrequired = true\nexempt = [{ path = \"gradle.properties\", lines = \"^version=\" }]\n"
    }
}

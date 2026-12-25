package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.support.PUSH_CHECK_SECONDS
import de.seuhd.codeslop.cli.support.words
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/** `check-push` on a push with binary files, which need no review and add no changed lines (ADR 009). */
@Timeout(value = PUSH_CHECK_SECONDS, unit = TimeUnit.SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class PushCheckBinaryFilesTest {
    @TempDir
    lateinit var work: Path

    @Test
    fun `passes a push of only binary files, and counts no line of a binary file in the review that it asks for`() {
        val reviews = Reviews(work)
        val bare = reviews.remote()
        reviews.repository.git("push", "-q", "origin", "main")
        val push = {
            val old = reviews.repository.git("ls-remote", bare.toString(), REF).substringBefore('\t')
            val update = PushCheck.Update(REF, reviews.head(), REF, old)
            PushCheck(reviews.root).check(listOf(update), bare.toString())
        }
        reviews.commit("assets/logo.png", "\u0000one\n")
        val binary = push()
        reviews.repository.git("push", "-q", "origin", "main")
        reviews.repository.write("assets/logo.png", "\u0000" + "two\n".repeat(LINES))
        reviews.commit("src/app.sh", "echo two\n")

        val mixed = push()

        assertThat(binary.exitCode).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(mixed.issues.map { it.kind }).containsExactly("commit-without-review-record")
        assertThat(
            mixed.issues
                .single()
                .message
                .words()
        ).containsSubsequence("short", "2")
    }

    private companion object {
        const val REF = "refs/heads/main"
        const val LINES = 200
    }
}

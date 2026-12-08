package de.seuhd.codeslop.cli

import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.support.isolatedGit
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlin.io.path.readText

/**
 * The confirmation of `review-tests` and `review-tests-diff` runs the tests on a copy with a Git directory of its own.
 * A container that gets only the copy can then run them, as seuhd-infra runs its tests in a container of
 * `tests/Dockerfile`. The checkout of the user is a linked worktree as in seuhd-infra on 2026-12-03: a branch with a
 * commit that `main` lacks, a changed test, an untracked fixture, and an ignored log. It stays as it was. The
 * verification pass of `adversarial-review-diff` brings the head of a review record into such a copy.
 */
class SkillCopiesTest {
    @TempDir
    lateinit var work: Path

    private val skills: Path = Path.of(System.getProperty("user.dir")).parent.resolve("plugins/code-slop/skills")
    private val scratch by lazy { Files.createDirectories(work.resolve("scratch")) }
    private val copy by lazy { scratch.resolve("copy") }

    private fun block(
        skill: String,
        command: String
    ): String =
        BLOCK
            .findAll(skills.resolve("$skill/SKILL.md").readText())
            .map { it.groupValues[1].trimIndent() }
            .single { command in it }

    private fun sh(
        script: String,
        root: Path
    ): String {
        val process =
            ProcessBuilder("sh", "-c", "set -e\n$script")
                .directory(root.toFile())
                .redirectErrorStream(true)
                .apply {
                    environment()["root"] = root.toString()
                    environment()["scratch"] = scratch.toString()
                    environment()["GIT_CONFIG_GLOBAL"] = "/dev/null"
                    environment()["GIT_CONFIG_NOSYSTEM"] = "1"
                }.start()
        val output = process.inputStream.bufferedReader().readText()
        check(process.waitFor(TIMEOUT, TimeUnit.SECONDS) && process.exitValue() == 0) { output }
        return output.trim()
    }

    private fun checkout(): Path {
        val repository = Repository(work.resolve("repository"))
        repository.write(".gitignore", "*.log\n")
        repository.write("mac/agent.sh", "CACHE_SECONDS=21600\n")
        repository.write("tests/mac-agent.bats", "@test \"cache\" {\n    true\n}\n")
        repository.commit()
        val root = work.resolve("checkout")
        repository.git("worktree", "add", "-q", "-b", "mac-commands", root.toString())
        Files.writeString(root.resolve("mac/agent.sh"), "CACHE_SECONDS=21600\nRETRY_SECONDS=3600\n")
        git(root, "commit", "-q", "--no-verify", "-a", "-m", "feat: retry")
        Files.writeString(
            root.resolve("tests/mac-agent.bats"),
            $$"@test \"cache\" {\n    [ \"$CACHE_SECONDS\" -eq 21600 ]\n}\n"
        )
        Files.createDirectories(root.resolve("tests/fixtures"))
        Files.writeString(root.resolve("tests/fixtures/brew-outdated.json"), "{}\n")
        Files.writeString(root.resolve("agent.log"), "run\n")
        return root.toRealPath()
    }

    private fun git(
        dir: Path,
        vararg args: String
    ): String {
        val process = isolatedGit(dir, args.toList()).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText()
        check(
            process.waitFor(TIMEOUT, TimeUnit.SECONDS) && process.exitValue() == 0
        ) { "git ${args.toList()}: $output" }
        return output.trim()
    }

    private fun state(root: Path): List<String> =
        listOf(
            git(root, "rev-parse", "HEAD"),
            git(root, "status", "--porcelain"),
            git(root, "worktree", "list", "--porcelain"),
            git(root, "stash", "list")
        )

    @Test
    fun `review-tests copies HEAD of the checkout with a Git directory that works without the checkout`() {
        val root = checkout()
        val before = state(root)

        sh(block("review-tests", "git clone"), root)
        Files.move(work.resolve("repository"), work.resolve("moved"))

        assertThat(git(copy, "rev-parse", "HEAD")).isEqualTo(before.first())
        assertThat(git(copy, "status", "--porcelain")).isEmpty()
        assertThat(copy.resolve("mac/agent.sh").readText()).contains("RETRY_SECONDS")
        Files.move(work.resolve("moved"), work.resolve("repository"))
        assertThat(state(root)).isEqualTo(before)
    }

    @Test
    fun `review-tests-diff brings the changed and the untracked files into the copy and leaves the checkout`() {
        val root = checkout()
        val before = state(root)

        sh(block("review-tests", "git clone"), root)
        sh(block("review-tests-diff", "ls-files"), root)

        assertThat(copy.resolve("tests/mac-agent.bats").readText()).contains("-eq 21600")
        assertThat(copy.resolve("tests/fixtures/brew-outdated.json")).exists()
        assertThat(copy.resolve("agent.log")).doesNotExist()
        assertThat(git(copy, "status", "--porcelain").lines().map(String::trim))
            .containsExactlyInAnyOrder("M tests/mac-agent.bats", "?? tests/fixtures/")
        assertThat(state(root)).isEqualTo(before)
    }

    @Test
    fun `review-tests-diff leaves the copy as it is when the working tree has no change`() {
        val root = checkout()
        git(root, "add", "-A")
        git(root, "commit", "-q", "--no-verify", "-m", "test: check the cache")

        sh(block("review-tests", "git clone"), root)
        sh(block("review-tests-diff", "ls-files"), root)

        assertThat(git(copy, "status", "--porcelain")).isEmpty()
    }

    @Test
    fun `the verification pass diffs the fix round against the head of the review record in the copy`() {
        val root = checkout()
        val reviewed = git(root, "rev-parse", "HEAD")
        val record = "${git(root, "rev-parse", "HEAD~1^{tree}")}-${git(root, "rev-parse", "HEAD^{tree}")}"
        git(root, "update-ref", "refs/code-slop/reviews/$record", reviewed)
        Files.writeString(root.resolve("mac/agent.sh"), "CACHE_SECONDS=21600\nRETRY_SECONDS=600\n")
        git(root, "commit", "-q", "--no-verify", "-m", "fix: retry after ten minutes", "mac/agent.sh")
        val before = state(root)

        sh(block("adversarial-review", "git clone"), root)
        sh("record=$record\n${block("adversarial-review-diff", "refs/code-slop/reviews")}", root)

        assertThat(git(scratch.resolve("base"), "rev-parse", "refs/code-slop/reviews/$record")).isEqualTo(reviewed)
        assertThat(scratch.resolve("change.diff").readText())
            .contains("-RETRY_SECONDS=3600", "+RETRY_SECONDS=600")
            .doesNotContain("mac-agent.bats")
        assertThat(state(root)).isEqualTo(before)
    }

    @Test
    fun `the review of the first push diffs the whole tree from the empty tree in the copy`() {
        val root = checkout()
        val before = state(root)

        sh(block("adversarial-review", "git clone"), root)
        sh(block("adversarial-review-diff", "hash-object -t tree"), root)

        assertThat(scratch.resolve("change.diff").readText())
            .contains("+CACHE_SECONDS=21600", "+RETRY_SECONDS=3600", "tests/mac-agent.bats")
        assertThat(state(root)).isEqualTo(before)
    }

    private companion object {
        const val TIMEOUT = 60L
        val BLOCK = Regex("^ *```sh\\n(.*?)^ *```$", setOf(RegexOption.MULTILINE, RegexOption.DOT_MATCHES_ALL))
    }
}

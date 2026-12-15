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
 * The review skills run the tests and tools of a repository on a copy with its own Git directory, so that a container
 * that gets only the copy can run them. seuhd-infra, for example, runs its tests in a container from
 * `tests/Dockerfile`. The user's checkout is a linked worktree, as in seuhd-infra on 2026-12-03, with a branch with a
 * commit that `main` lacks, a changed test, an untracked fixture, and an ignored log. The checkout stays unchanged. The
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
    fun `review-tests brings the changed and the untracked files into the copy and leaves the checkout`() {
        val root = checkout()
        val before = state(root)

        sh(block("review-tests", "git clone"), root)
        sh(block("review-tests", "ls-files"), root)

        assertThat(copy.resolve("tests/mac-agent.bats").readText()).contains("-eq 21600")
        assertThat(copy.resolve("tests/fixtures/brew-outdated.json")).exists()
        assertThat(copy.resolve("agent.log")).doesNotExist()
        assertThat(git(copy, "status", "--porcelain").lines().map(String::trim))
            .containsExactlyInAnyOrder("M tests/mac-agent.bats", "?? tests/fixtures/")
        assertThat(state(root)).isEqualTo(before)
    }

    @Test
    fun `review-tests leaves the copy as it is when the working tree has no change`() {
        val root = checkout()
        git(root, "add", "-A")
        git(root, "commit", "-q", "--no-verify", "-m", "test: check the cache")

        sh(block("review-tests", "git clone"), root)
        sh(block("review-tests", "ls-files"), root)

        assertThat(git(copy, "status", "--porcelain")).isEmpty()
    }

    private fun commentsCopy(root: Path): String {
        sh(block("review-comments", "git clone"), root)
        sh(block("review-comments", "tar -C"), root)
        sh(block("review-comments", "add -A"), root)
        return block("review-comments", "diff --name-only")
    }

    @Test
    fun `review-comments does not list a file of the copy after a run of a tool that changes nothing`() {
        val root = checkout()
        val listing = commentsCopy(root)

        val changed = sh(listing, root)

        assertThat(changed).isEmpty()
        assertThat(copy.resolve("tests/fixtures/brew-outdated.json")).exists()
    }

    @Test
    fun `review-comments lists the files that a formatter changed in the copy and restores them for the next run`() {
        val root = checkout()
        val before = state(root)
        val listing = commentsCopy(root)
        Files.writeString(copy.resolve("tests/mac-agent.bats"), "@test \"cache\" { true; }\n")
        Files.writeString(copy.resolve("mac/agent.sh"), "CACHE_SECONDS=21600\n\nRETRY_SECONDS=3600\n")
        Files.writeString(copy.resolve("mac/generated.sh"), "true\n")

        val changed = sh(listing, root)
        sh(block("review-comments", "clean -fdq"), root)

        assertThat(changed.lines())
            .containsExactlyInAnyOrder("mac/agent.sh", "tests/mac-agent.bats", "mac/generated.sh")
        assertThat(sh(listing, root)).isEmpty()
        assertThat(copy.resolve("tests/mac-agent.bats")).hasSameTextualContentAs(root.resolve("tests/mac-agent.bats"))
        assertThat(copy.resolve("tests/fixtures/brew-outdated.json")).exists()
        assertThat(state(root)).isEqualTo(before)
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

    @Test
    fun `each skill names the step of review-tests that makes the copy by its number and its title`() {
        val steps =
            STEP
                .findAll(skills.resolve("review-tests/SKILL.md").readText())
                .associate { it.groupValues[1] to (it.groupValues[2] to it.groupValues[3]) }
        val references =
            listOf("review-tests", "review-tests-diff").flatMap { skill ->
                REFERENCE.findAll(skills.resolve("$skill/SKILL.md").readText()).map { skill to it.groupValues }.toList()
            }

        assertThat(references.map { it.first }.distinct())
            .containsExactlyInAnyOrder("review-tests", "review-tests-diff")
        assertThat(references).allSatisfy { (_, reference) ->
            val (title, body) = steps.getValue(reference[1])
            assertThat(title).isEqualTo(reference[2])
            assertThat(body).contains("git clone", "ls-files -z")
        }
    }

    @Test
    fun `review-comments and review-writing make the copy with the commands of review-tests`() {
        val clone = block("review-tests", "git clone")
        val files = block("review-tests", "ls-files")

        assertThat(listOf("review-comments", "review-writing")).allSatisfy { skill ->
            assertThat(listOf(block(skill, "git clone"), block(skill, "tar -C"))).containsExactly(clone, files)
        }
    }

    private companion object {
        const val TIMEOUT = 60L
        val BLOCK = Regex("^ *```sh\\n(.*?)^ *```$", setOf(RegexOption.MULTILINE, RegexOption.DOT_MATCHES_ALL))
        val STEP =
            Regex(
                """^(\d+)\. \*\*([^*]+?)\.\*\*(.*?)(?=^\d+\. \*\*|^#|\z)""",
                setOf(RegexOption.MULTILINE, RegexOption.DOT_MATCHES_ALL)
            )
        val REFERENCE = Regex("""step (\d+), \*\*([^*]+)\*\*""")
    }
}

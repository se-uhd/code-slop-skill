package de.seuhd.codeslop.cli.checks.commit

import de.seuhd.codeslop.cli.check.CheckRequest
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.CheckTarget
import de.seuhd.codeslop.cli.checks.CommitCheck
import de.seuhd.codeslop.cli.checks.testing.GitRepository
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

// code-slop: allow-file repeats-production-text the messages are the contract with the old checks, which the parity
// runs compare

/** The check of commit messages, with the format of a required body of bullets unless a test names another. */
class CommitCheckTest {
    @TempDir
    private lateinit var dir: Path

    private val check = CommitCheck()

    private fun check(
        repository: GitRepository,
        target: CheckTarget,
        toml: String = BULLETS
    ): CheckResult = check.check(CheckRequest(repository.root, Config(Toml.parse(toml)), target))

    @Test
    fun `a range leaves out merges and bots, and reports each other commit with its short id`() {
        val repository = GitRepository.init(dir.resolve("repo"))
        repository.commit("test@example.org", "docs: fix a typo\n\n- Correct the name of the task.")
        repository.commit("49699333+dependabot[bot]@users.noreply.github.com", "Bump a library from 1.0 to 1.1")
        repository.branch("side")
        repository.commit("test@example.org", "test: add a case\n\n- Cover the empty message.")
        repository.switchAndMerge("main", "side")
        val clean = check(repository, CheckTarget.Commits("HEAD"))
        val sha = repository.commit("test@example.org", "Add a feature")

        val broken = check(repository, CheckTarget.Commits("HEAD"))

        assertThat(clean.exitCode).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(broken.violations.map { it.toString() }).containsExactly(
            "commit ${sha.take(7)}: the subject 'Add a feature' must have the form 'type(scope): description' with a " +
                "type of feat, fix, docs, refactor, test, build, ci, chore, perf, or revert",
            "commit ${sha.take(7)}: a blank line and at least one bullet must follow the subject"
        )
        assertThat(broken.exitCode).isEqualTo(CheckResult.EXIT_VIOLATIONS)
    }

    @Test
    fun `the authors to skip come from the configuration`() {
        val repository = GitRepository.init(dir.resolve("repo"))
        repository.commit("1+app[bot]@users.noreply.github.com", "Update the metadata")
        repository.commit("49699333+dependabot[bot]@users.noreply.github.com", "Bump a library")

        val result = check(repository, CheckTarget.Commits("HEAD"), "${BULLETS}skip-authors = [\"*dependabot*\"]\n")

        assertThat(result.violations.map { it.path }).hasSize(2).allMatch { it.startsWith("commit ") }
    }

    @Test
    fun `an empty list of authors to skip checks the commits of bots as well`() {
        val repository = GitRepository.init(dir.resolve("repo"))
        val sha = repository.commit("49699333+dependabot[bot]@users.noreply.github.com", "Bump a library")

        val result = check(repository, CheckTarget.Commits("HEAD"), "[commit]\nskip-authors = []\n")

        assertThat(result.violations.map { it.path }.distinct()).containsExactly("commit ${sha.take(7)}")
    }

    @Test
    fun `a message file is labeled, and the advice and the example follow the violations`() {
        val repository = GitRepository.init(dir.resolve("repo"))
        val file = Files.writeString(dir.resolve("message"), "docs: fix a typo.\n\n- a\n")
        val toml =
            "${BULLETS}advice = \"Write the message as ADR 13 describes, for example:\"\n" +
                "example = [\"docs: fix a typo\", \"\", \"- Correct the name.\"]\n"

        val result = check(repository, CheckTarget.MessageFile(file), toml)

        assertThat(
            result.violations.map { it.toString() }
        ).containsExactly("commit message: the subject ends with a period")
        assertThat(result.notes).containsExactly(
            "Write the message as ADR 13 describes, for example:",
            "  docs: fix a typo",
            "  ",
            "  - Correct the name."
        )
    }

    @Test
    fun `the configuration sets the most words and lines of the summary`() {
        val repository = GitRepository.init(dir.resolve("repo"))
        val message = "docs: fix a typo\n\nThe README named\nthe wrong task.\n\n- a\n"
        val file = Files.writeString(dir.resolve("message"), message)
        val toml = "${BULLETS}max-summary-words = 4\nmax-summary-lines = 1\n"

        val defaults = check(repository, CheckTarget.MessageFile(file))
        val configured = check(repository, CheckTarget.MessageFile(file), toml)

        assertThat(defaults.violations).isEmpty()
        assertThat(configured.violations.map { it.message }).containsExactly(
            "the summary has 2 lines, more than 1",
            "the summary has 6 words, more than 4"
        )
    }

    @Test
    fun `a message file is not checked while Git records a merge, unless the configuration asks for it`() {
        val repository = GitRepository.init(dir.resolve("repo"))
        repository.commit("test@example.org", "docs: fix a typo\n\n- a")
        Files.writeString(repository.root.resolve(".git/MERGE_HEAD"), repository.head() + "\n")
        val file = Files.writeString(dir.resolve("message"), "Merge branch 'side'\n")

        val merge = check(repository, CheckTarget.MessageFile(file))
        val checked = check(repository, CheckTarget.MessageFile(file), "${BULLETS}check-merges = true\n")

        assertThat(merge.exitCode).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(checked.violations).hasSize(2)
    }

    @Test
    fun `the scopes of the directories of the worktree join the scopes of the configuration`() {
        val repository = GitRepository.init(dir.resolve("repo"))
        repository.write("trip/plugin.json", "{}")
        repository.write("internal/mdsafe/a.go", "package mdsafe")
        repository.write("docs/README.md", "# Docs")
        val toml = "[commit]\nscopes = [\"deps\"]\nscope-directories = [\"*/plugin.json\", \"internal/*\"]\n"
        val subjects = listOf("trip", "mdsafe", "deps", "docs")

        val failing =
            subjects.filter { scope ->
                val file = Files.writeString(dir.resolve("message"), "feat($scope): add a case\n\n- Cover it.\n")
                check(repository, CheckTarget.MessageFile(file), toml).exitCode != CheckResult.EXIT_CLEAN
            }

        assertThat(failing).containsExactly("docs")
    }

    @Test
    fun `a message file in another encoding than UTF-8 is checked, not a failure`() {
        val repository = GitRepository.init(dir.resolve("repo"))
        val file = Files.write(dir.resolve("message"), "docs: f\u00fcr alle.\n\n- a\n".toByteArray(Charsets.ISO_8859_1))

        val result = check(repository, CheckTarget.MessageFile(file))

        assertThat(result.failures).isEmpty()
        assertThat(result.exitCode).isEqualTo(CheckResult.EXIT_VIOLATIONS)
    }

    @Test
    fun `a missing message file and a broken range are failures, not violations`() {
        val repository = GitRepository.init(dir.resolve("repo"))
        repository.commit("test@example.org", "docs: fix a typo\n\n- a")

        val missing = check(repository, CheckTarget.MessageFile(dir.resolve("missing")))
        val range = check(repository, CheckTarget.Commits("no-such-branch..HEAD"))

        assertThat(missing.exitCode).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(missing.failures.single()).startsWith("Cannot read the message file ")
        assertThat(range.exitCode).isEqualTo(CheckResult.EXIT_FAILURE)
    }

    @Test
    fun `checks no format without a table commit, and names that it checks nothing without the writing rules`() {
        val repository = GitRepository.init(dir.resolve("repo"))
        repository.commit("test@example.org", "Add a greeting\n\nThe app greets the user.")
        val file = Files.writeString(dir.resolve("message"), "Add a greeting\n")

        val range = check(repository, CheckTarget.Commits("HEAD"), "")
        val message = check(repository, CheckTarget.MessageFile(file), "")
        val writing = check(repository, CheckTarget.Commits("HEAD"), "[writing]\nkinds = [\"commit\"]\n")

        assertThat(listOf(range, message, writing).map { it.exitCode }).containsOnly(CheckResult.EXIT_CLEAN)
        assertThat(range.notes.single()).contains("[commit]")
        assertThat(writing.notes).isEmpty()
    }

    @Test
    fun `an empty table commit checks the subject of Conventional Commits and lets the body be free text`() {
        val repository = GitRepository.init(dir.resolve("repo"))
        repository.commit("test@example.org", "feat: add a greeting\n\nThe app greets the user.\n\nIt says hello.")
        val good = check(repository, CheckTarget.Commits("HEAD"), "[commit]\n")
        val sha = repository.commit("test@example.org", "Add a greeting")

        val bad = check(repository, CheckTarget.Commits("HEAD^!"), "[commit]\n")

        assertThat(good.exitCode).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(bad.violations.map { it.path }).containsExactly("commit ${sha.take(7)}")
    }

    @Test
    fun `a body style that is neither free nor bullets is a failure`() {
        val repository = GitRepository.init(dir.resolve("repo"))
        repository.commit("test@example.org", "docs: fix a typo\n\n- a")

        val result = check(repository, CheckTarget.Commits("HEAD"), "[commit]\nbody = \"bullet\"\n")

        assertThat(result.exitCode).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(result.failures.single()).contains("bullet")
    }

    private companion object {
        const val BULLETS =
            "[commit]\nbody = \"bullets\"\nbody-required = true\nscope-pattern = \"[a-z0-9-]+\"\nmax-subject = 72\n" +
                "max-line = 72\nsubject-period = false\n"
    }
}

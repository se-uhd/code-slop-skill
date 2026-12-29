package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.check.Check
import de.seuhd.codeslop.cli.check.CheckRequest
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.Issue
import de.seuhd.codeslop.cli.check.row
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.support.OutputRows
import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.tests.SuppressionExample
import de.seuhd.codeslop.cli.tests.TestScanCheck
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime

/**
 * `check-changed-files` at the end of a turn checks the files that differ from HEAD and the untracked files with the
 * configuration of HEAD. It asks about new Markdown files, and it blocks again only when a finding of its last block is
 * gone and no finding is new (ADR 003).
 */
class ChangedFilesTest {
    @TempDir
    lateinit var work: Path

    private val repository by lazy { Repository(work.resolve("repo")) }
    private val sleepyTest = "src/test/kotlin/SleepyTest.kt"
    private val sleepy =
        "import org.junit.jupiter.api.Test\n\nclass SleepyTest {\n    @Test\n    fun x() {\n" +
            "        Thread.sleep(10)\n    }\n}\n"

    private fun configure(config: String) {
        repository.write("code-slop.toml", config)
        repository.commit()
    }

    // ADR-003 the findings and the notes of a call in one worktree, and whether it blocks the end of the turn
    private class Outcome(
        val issues: List<Issue>,
        val notes: List<String>,
        val blocks: Boolean
    )

    private fun check(
        session: String? = "s-1",
        tests: Check = TestScanCheck(),
        root: Path = repository.root
    ): Outcome {
        val end = TurnEnd(listOf(root), tests).check(session)
        return end.worktrees.values
            .single()
            .let { Outcome(it.issues, it.notes, end.blocks) }
    }

    private fun issues(outcome: Outcome): String = outcome.issues.joinToString("\n")

    private fun failing(result: () -> CheckResult): Check =
        object : Check {
            override val name = "scan-tests"

            override fun check(request: CheckRequest): CheckResult = result()
        }

    @Test
    fun `blocks on a check that ends with an error or fails, as a finding of the place and the kind of the failure`() {
        repository.write("README.md", "x\n")
        repository.commit()
        repository.write(sleepyTest, sleepy)
        val broken = failing { error("the scan broke") }
        val unread = failing { CheckResult(failures = listOf(row("unreadable-test-file", "cannot read", sleepyTest))) }

        val errors = check("s-1", broken)
        val failures = check("s-2", unread)

        assertThat(errors.blocks).isTrue()
        assertThat(errors.issues.map { it.path to it.kind }).contains("" to "failed-check")
        assertThat(failures.issues.map { it.path to it.kind }).contains(sleepyTest to "unreadable-test-file")
    }

    @Test
    fun `lets a turn end without findings when the changed files are clean`() {
        configure("[tests]\n")
        repository.write(
            "src/test/kotlin/CleanTest.kt",
            "class CleanTest {\n    fun x() {\n        check(1 == 1)\n    }\n}\n"
        )

        val outcome = check()

        assertThat(outcome.issues).isEmpty()
        assertThat(outcome.blocks).isFalse()
    }

    @Test
    fun `blocks on a changed test file that was committed before, and leaves an ignored file and a link to it out`() {
        repository.write(".gitignore", "generated/\n")
        repository.write(sleepyTest, "class SleepyTest\n")
        repository.commit()
        repository.write(sleepyTest, sleepy)
        repository.write("generated/$sleepyTest", sleepy)
        Files.createSymbolicLink(
            repository.root.resolve("src/test/kotlin/LinkTest.kt"),
            repository.root.resolve("generated/$sleepyTest")
        )

        val outcome = check()

        assertThat(outcome.blocks).isTrue()
        assertThat(issues(outcome)).contains("$sleepyTest:6: [fixed-wait]").doesNotContain("generated/")
    }

    @ParameterizedTest
    @ValueSource(strings = ["[hook]\nstop = false\n", "[hook\n"])
    fun `reads the configuration of HEAD, whatever the agent wrote into the configuration without a commit`(
        config: String
    ) {
        repository.write("README.md", "x\n")
        repository.commit()
        repository.write(sleepyTest, sleepy)
        repository.write("code-slop.toml", config)

        val outcome = check()

        assertThat(outcome.blocks).isTrue()
        assertThat(outcome.notes).anyMatch { it.startsWith("code-slop.toml: [changed-configuration-file] ") }
    }

    @Test
    fun `turns the checks of the changed files off with stop = false of the configuration of HEAD`() {
        configure("[hook]\nstop = false\n")
        repository.write(sleepyTest, sleepy)

        assertThat(check().issues).isEmpty()
    }

    @Test
    fun `blocks on a test file that the scan may not open, and reads one over two million bytes`() {
        val closed = "src/test/kotlin/ClosedTest.kt"
        val large = "src/test/kotlin/LargeTest.kt"
        repository.write("README.md", "x\n")
        repository.commit()
        repository.write(closed, "class ClosedTest\n")
        Files.setPosixFilePermissions(repository.root.resolve(closed), emptySet())
        repository.write(large, sleepy + "// ${"padding ".repeat(12)}\n".repeat(LARGE_LINES))

        val outcome = check()

        assertThat(outcome.blocks).isTrue()
        assertThat(OutputRows.placesAndKinds(issues(outcome)))
            .contains(closed to "unreadable-test-file", "$large:6" to "fixed-wait")
    }

    @Test
    fun `blocks on a raise of the baseline in the working tree and on a test with fewer assertions than at HEAD`() {
        val test = "src/test/kotlin/CartTest.kt"
        val checked =
            "import org.assertj.core.api.Assertions.assertThat\nimport org.junit.jupiter.api.Test\n\n" +
                "class CartTest {\n    @Test\n    fun total() {\n        assertThat(total()).isEqualTo(3)\n" +
                "        assertThat(count()).isEqualTo(1)\n    }\n}\n"
        repository.write(test, checked)
        repository.write("code-slop-baseline.csv", "rule,file,count\nfixed-wait,$test,1\n")
        repository.commit()
        repository.write("code-slop-baseline.csv", "rule,file,count\nfixed-wait,$test,2\n")
        repository.write(test, checked.replace("        assertThat(count()).isEqualTo(1)\n", ""))

        val found = issues(check())

        assertThat(found).contains("code-slop-baseline.csv: [raised-baseline-count]", "$test: [fewer-assertions]")
    }

    @Test
    fun `advises a suppression comment only for a finding of a check that reads suppression comments`() {
        val test = "src/test/kotlin/CartTest.kt"
        repository.write(test, "class CartTest\n")
        repository.write("code-slop-baseline.csv", "rule,file,count\nfixed-wait,$test,1\n")
        configure("[hook]\nstop-texts = true\n")
        val directive = SuppressionExample(Config.committed(repository.root)).directive()
        val advised = { outcome: Outcome -> outcome.notes.any { directive in it } }

        repository.write("CHANGELOG.md", "# Notes\n")
        val markdown = check(session = null)
        repository.write("code-slop-baseline.csv", "rule,file,count\nfixed-wait,$test,2\n")
        val baseline = check(session = null)
        repository.write(sleepyTest, sleepy)
        val scan = check(session = null)

        assertThat(issues(markdown)).contains("CHANGELOG.md:1: [wrong-title]")
        assertThat(issues(baseline)).contains("code-slop-baseline.csv: [raised-baseline-count]")
        assertThat(listOf(markdown, baseline).map(advised)).containsExactly(false, false)
        assertThat(issues(scan)).contains("$sleepyTest:6: [fixed-wait]")
        assertThat(advised(scan)).isTrue()
    }

    // ADR-005 the findings of check-changed-files in the repository [name] with the configuration [config], the files
    // [committed] at HEAD, and the files [changed] in the worktree, and whether a note names the suppression comment
    // itself, apart from the note of the scan with the form of a comment marker
    private fun advice(
        name: String,
        config: String,
        committed: Map<String, String>,
        changed: Map<String, String>
    ): Pair<List<Issue>, Boolean> {
        val other = Repository(work.resolve(name))
        other.write("code-slop.toml", config)
        committed.forEach { [path, text] -> other.write(path, text) }
        other.commit()
        changed.forEach { [path, text] -> other.write(path, text) }
        val outcome = check(session = null, root = other.root)
        val directive = SuppressionExample(Config.committed(other.root)).directive()
        return outcome.issues to outcome.notes.any { "`$directive`" in it }
    }

    @Test
    fun `advises no suppression comment for a finding that no suppression comment can cover`() {
        val test = "src/test/kotlin/CartTest.kt"
        val cart =
            "import org.assertj.core.api.Assertions.assertThat\nimport org.junit.jupiter.api.Test\n\n" +
                "class CartTest {\n    @Test\n    fun total() {\n        assertThat(total()).isEqualTo(3)\n" +
                "        assertThat(count()).isEqualTo(1)\n    }\n}\n"
        val weaker = cart.replace("        assertThat(count()).isEqualTo(1)\n", "")
        val allowed = cart.replace("    @Test\n", "    // code-slop: allow fixed-wait the clock\n    @Test\n")
        val texts = "[comments]\nlanguages = [\"shell\"]\n[hook]\nstop-texts = true\n"
        val narrative = "#!/bin/sh\ntrue\n# A narrative comment.\ntrue\n"

        val cases =
            listOf(
                advice("weakened", "[tests]\n", mapOf(test to cart), mapOf(test to weaker)),
                advice("allowed", "[tests]\n", mapOf(test to cart), mapOf(test to allowed)),
                advice("switched", "[rules.flaky-test]\nenabled = false\n", emptyMap(), mapOf(test to cart)),
                advice("reference", texts, emptyMap(), mapOf("scripts/a.sh" to narrative))
            )

        assertThat(cases.take(3).map { [issues, _] -> issues.map { it.path to it.kind } })
            .containsExactly(
                listOf(test to "fewer-assertions"),
                listOf(test to "unused-suppression-comment"),
                listOf("code-slop.toml" to "rule-turned-off-without-reason")
            )
        assertThat(cases.last().first.map { it.path }).containsExactly("scripts/a.sh")
        assertThat(cases.map { it.second }).containsOnly(false)
    }

    @Test
    fun `advises a suppression comment for a finding of check-comments that a suppression comment covers`() {
        val config = "[comments]\nlanguages = [\"shell\"]\nmax-line-length = 40\n[hook]\nstop-texts = true\n"
        val script = "#!/bin/sh\n# External: https://example.org/a the reason of this line goes on\ntrue\n"

        val [issues, advised] = advice("long", config, emptyMap(), mapOf("scripts/a.sh" to script))

        assertThat(issues.map { it.path to it.line }).containsExactly("scripts/a.sh" to 2)
        assertThat(advised).isTrue()
    }

    @Test
    fun `advises no suppression comment for a changed test file that the comparison cannot read`() {
        val lost = "src/test/kotlin/LostTest.kt"
        repository.write(lost, "class LostTest\n")
        repository.commit()
        repository.write(lost, "class LostTest\n// x\n")
        Files.setPosixFilePermissions(repository.root.resolve(lost), emptySet())
        val directive = SuppressionExample(Config.committed(repository.root)).directive()

        val outcome = check(session = null)

        assertThat(outcome.blocks).isTrue()
        assertThat(outcome.issues.map { it.path to it.kind }).contains(lost to "failed-comparison")
        assertThat(outcome.notes).noneMatch { directive in it }
    }

    @Test
    fun `adds the findings of the text checks of the changed files only with stop-texts`() {
        val script = "scripts/a.sh"
        configure("[comments]\nlanguages = [\"shell\"]\n")
        repository.write(script, "#!/bin/sh\ntrue\n# A narrative comment.\ntrue\n")
        val without = check()
        configure("[comments]\nlanguages = [\"shell\"]\n[hook]\nstop-texts = true\n")
        repository.write(script, "#!/bin/sh\ntrue\n# Another narrative comment.\ntrue\n")

        val with = check()

        assertThat(without.issues).isEmpty()
        assertThat(issues(with)).contains("$script:3:", "[comment-that-is-not-a-reference]")
    }

    @Test
    fun `names the Git hooks that Git does not run, without a block`() {
        configure("[tests]\n")
        repository.write(".githooks/commit-msg", "#!/bin/sh\nexit 0\n")

        val outcome = check()

        assertThat(outcome.blocks).isFalse()
        assertThat(outcome.notes).anyMatch { "core.hooksPath .githooks" in it }
    }

    @Test
    fun `names each new Markdown file once per session, after a block that named it`() {
        configure("[hook]\nreview-documents = true\n")
        repository.write("NOTES.md", "# Notes\n")
        repository.write("docs/plan.MD", "# Plan\n")
        repository.write("notes.txt", "x\n")

        val first = check()
        val again = check()
        val other = check("s-2")

        assertThat(first.blocks).isTrue()
        assertThat(first.issues.map { it.path to it.line }).containsExactlyInAnyOrder(
            "NOTES.md" to null,
            "docs/plan.MD" to null
        )
        assertThat(issues(first)).contains("[new-markdown-file]")
        assertThat(first.notes.last()).contains("review-documents")
        assertThat(again.issues).isEmpty()
        assertThat(other.blocks).isTrue()
    }

    @Test
    fun `names a new Markdown file again at the next block when the call that first named it did not block`() {
        configure("[hook]\nreview-documents = true\n")
        repository.write(sleepyTest, sleepy)
        val first = check()
        repository.write("NOTES.md", "# Notes\n")

        val more = check()
        val next = check()

        assertThat(listOf(first.blocks, more.blocks, next.blocks)).containsExactly(true, false, true)
        assertThat(more.issues.map { it.path }).contains("NOTES.md")
        assertThat(next.issues.map { it.path }).contains("NOTES.md")
    }

    @Test
    fun `asks about no Markdown file without review-documents or without a session`() {
        configure("[tests]\n")
        repository.write("NOTES.md", "# Notes\n")
        val off = check()
        configure("[hook]\nreview-documents = true\n")
        repository.write("PLAN.md", "# Plan\n")

        val plain = check(null)

        assertThat(off.issues).isEmpty()
        assertThat(plain.issues).isEmpty()
    }

    @Test
    fun `blocks again after a call that let the turn end, as at the first call of the next turn`() {
        repository.write("README.md", "x\n")
        repository.commit()
        repository.write(sleepyTest, sleepy)

        val blocks = (1..4).map { check().blocks }

        assertThat(blocks).containsExactly(true, false, true, false)
    }

    @Test
    fun `blocks once more when a call adds a finding to those of the last block, as a call that lets the turn end`() {
        repository.write("README.md", "x\n")
        repository.commit()
        repository.write(sleepyTest, sleepy)
        val first = check()
        repository.write("src/test/kotlin/OtherTest.kt", sleepy.replace("SleepyTest", "OtherTest"))

        val more = check()
        val next = check()

        assertThat(listOf(first.blocks, more.blocks, next.blocks)).containsExactly(true, false, true)
        assertThat(more.issues).hasSize(2)
    }

    @Test
    fun `keeps the state of an old session, and blocks as at a first call once a state was deleted`() {
        repository.write("README.md", "x\n")
        repository.commit()
        repository.write(sleepyTest, sleepy)
        val first = check("old")
        val state = Session.stateDir(repository.root.resolve(".git"))
        val sessions = {
            Files.list(state).use { files ->
                files.filter { it.fileName.toString().startsWith("session-") }.toList()
            }
        }
        val old = sessions()
        old.forEach { Files.setLastModifiedTime(it, FileTime.fromMillis(0)) }
        check("new")
        val kept = old.all { Files.exists(it) }
        old.forEach(Files::delete)

        val again = check("old")

        assertThat(old).hasSize(1)
        assertThat(kept).isTrue()
        assertThat(listOf(first.blocks, again.blocks)).containsExactly(true, true)
    }

    private companion object {
        const val LARGE_LINES = 20_202
    }
}

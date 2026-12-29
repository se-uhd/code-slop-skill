package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.support.OutputRows
import de.seuhd.codeslop.cli.support.RecordedSession
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path

/**
 * `record-changed-files` at the start of a session and the later calls of `check-changed-files` in it (ADR 016),
 * through the command line. A finding blocks only in a file that changed after the start, and the findings of the other
 * files follow below a heading of their own.
 */
class RecordChangedFilesTest : RecordedSession() {
    @Test
    fun `only shows the finding of a file that changed before the start, and blocks after a change of the file`() {
        repository.write(other, sleepy(10))

        val started = start()
        val before = endTurn()
        repository.write(other, sleepy(10) + "\n")
        val after = endTurn()

        assertThat(started).isEqualTo(Run(CheckResult.EXIT_CLEAN, "", emptyList()))
        assertThat(before.code).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(before.rows).containsExactly(otherHeading, "$other:6" to "fixed-wait")
        assertThat(after.code).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(after.rows).startsWith(blockHeading, "$other:6" to "fixed-wait").doesNotContain(otherHeading)
    }

    @Test
    fun `blocks on a file that changed after the start and lists the other findings last, below their heading`() {
        repository.write(other, sleepy(10))
        start()
        repository.write(own, sleepy(10))

        val result = endTurn()

        assertThat(result.code).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(result.rows).containsExactly(
            blockHeading,
            "$own:6" to "fixed-wait",
            null to "suppression-comment-example",
            null to "advice",
            otherHeading,
            "$other:6" to "fixed-wait"
        )
    }

    @Test
    fun `names the worktree in the heading of each group of findings`() {
        repository.write(other, sleepy(10))
        start()
        repository.write(own, sleepy(10))

        val headings =
            List(2) {
                val [_, _, err] = printed(listOf("check-changed-files", "--session", "s-1"))
                err.lines().filter { it.startsWith("code-slop: ") }
            }

        assertThat(headings.map { OutputRows.kinds(it.joinToString("\n")) }).containsExactly(
            listOf("blocking-issues", "issues-outside-the-session"),
            listOf("remaining-issues", "issues-outside-the-session")
        )
        assertThat(headings.flatten()).allSatisfy { assertThat(it).contains("${repository.root}") }
    }

    @Test
    fun `gives no advice on a suppression comment for a finding of a file that did not change in the session`() {
        val bats = "tests/other.bats"
        repository.write(bats, "@test \"waits\" {\n  sleep 1\n  [ 1 -eq 1 ]\n}\n")
        start()
        repository.write(own, sleepy(10))

        val result = endTurn()

        assertThat(result.rows).contains("$bats:2" to "fixed-wait")
        assertThat(result.rows.filter { it.second == "suppression-comment-example" }).hasSize(1)
    }

    @Test
    fun `blocks again after a fix in the files of the session while the finding of another file stays`() {
        repository.write(other, sleepy(10))
        start()

        val codes =
            listOf(sleepy(10, 20), sleepy(20), sleepy()).map {
                repository.write(own, it)
                endTurn().code
            }

        assertThat(codes)
            .containsExactly(CheckResult.EXIT_ISSUES, CheckResult.EXIT_ISSUES, CheckResult.EXIT_CLEAN)
    }

    @Test
    fun `keeps the first state of a session, also one without a changed file, when the session records again`() {
        start()
        repository.write(own, sleepy(10))

        val again = start()
        val result = endTurn()
        start("s-2")
        val next = endTurn("s-2")

        assertThat(again).isEqualTo(Run(CheckResult.EXIT_CLEAN, "", emptyList()))
        assertThat(result.code).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(result.rows).startsWith(blockHeading, "$own:6" to "fixed-wait")
        assertThat(next.code).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(next.rows).containsExactly(otherHeading, "$own:6" to "fixed-wait")
    }

    @Test
    fun `counts every changed file for a session or a worktree without a recorded state, and without a session`() {
        repository.write(other, sleepy(10))
        val linked = work.resolve("linked")
        repository.git("worktree", "add", "-q", "--detach", linked.toString())
        Files.createDirectories(linked.resolve(other).parent)
        Files.writeString(linked.resolve(other), sleepy(10))
        start()

        val results = listOf(endTurn("s-2"), endTurn(dir = linked), run("check-changed-files"))
        val recorded = start("s-3", linked)
        val known = endTurn("s-3", linked)

        assertThat(results).allSatisfy { result ->
            assertThat(result.code).isEqualTo(CheckResult.EXIT_ISSUES)
            assertThat(result.rows).startsWith(blockHeading, "$other:6" to "fixed-wait")
        }
        assertThat(recorded.code).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(known.code).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(known.rows).containsExactly(otherHeading, "$other:6" to "fixed-wait")
    }

    @Test
    fun `only shows a baseline that allowed more errors before the start, without the advice to restore it`() {
        repository.write(own, "class OwnTest\n")
        repository.write(baseline, entry(1))
        repository.commit()
        repository.write(baseline, entry(2))
        start()

        val before = endTurn()
        repository.write(baseline, entry(3))
        val after = endTurn()

        assertThat(before.code).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(before.rows).containsExactly(otherHeading, baseline to "raised-baseline-count")
        assertThat(after.code).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(after.rows)
            .startsWith(blockHeading, baseline to "raised-baseline-count", null to "advice")
            .doesNotContain(otherHeading)
    }

    @Test
    fun `only shows a malformed line of a baseline that changed before the start`() {
        repository.write(baseline, entry(1) + "no entry\n")
        start()
        repository.write(own, sleepy())

        val result = endTurn()

        assertThat(result.code).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(result.rows).containsExactly(otherHeading, "$baseline:3" to "malformed-baseline")
    }

    @Test
    fun `only shows a configuration that was loosened or deleted before the start, and blocks on a later change`() {
        val config = "code-slop.toml"
        repository.write(config, "[suppressions]\nafter = ['ADR-\\d{3} ']\n")
        repository.commit()
        Files.delete(repository.root.resolve(config))
        start()

        val deleted = endTurn()
        repository.write(config, "[hook]\nstop = true\n")
        val changed = endTurn()
        start("s-2")
        val loosened = endTurn("s-2")

        assertThat(listOf(deleted, loosened)).allSatisfy { result ->
            assertThat(result.code).isEqualTo(CheckResult.EXIT_CLEAN)
            assertThat(result.rows).endsWith(otherHeading, config to "loosened-configuration")
            assertThat(result.rows).doesNotContain(null to "advice")
        }
        assertThat(changed.code).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(changed.rows).startsWith(blockHeading, config to "loosened-configuration", null to "advice")
    }

    @Test
    fun `blocks when the session changes the target of a linked configuration or deletes one with a baseline path`() {
        val config = "code-slop.toml"
        repository.write("config/shared.toml", "[tests]\nbaseline = \"ci/b.csv\"\n")
        Files.createSymbolicLink(repository.root.resolve(config), Path.of("config/shared.toml"))
        repository.write("ci/b.csv", entry(1))
        repository.commit()
        listOf("s-1", "s-2").forEach(::start)

        repository.write("config/shared.toml", "[tests]\nbaseline = \"ci/c.csv\"\n")
        val changed = endTurn()
        Files.delete(repository.root.resolve(config))
        val deleted = endTurn("s-2")

        assertThat(listOf(changed, deleted)).allSatisfy {
            assertThat(it.code).isEqualTo(CheckResult.EXIT_ISSUES)
            assertThat(it.rows).startsWith(blockHeading, config to "moved-baseline")
        }
    }

    @Test
    fun `blocks when Git cannot read the baseline of HEAD that the session changes`() {
        repository.write(baseline, entry(1))
        repository.commit()
        start()
        val id = repository.git("rev-parse", "HEAD:$baseline").trim()
        Files.delete(repository.root.resolve(".git/objects/${id.take(2)}/${id.drop(2)}"))
        repository.write(baseline, entry(2))

        val result = endTurn()

        assertThat(result.code).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(result.rows.first()).isEqualTo(blockHeading)
        assertThat(result.rows.map { it.second }).contains("failed-check")
    }

    @Test
    fun `blocks on a raised baseline that Git ignores, that is staged without a commit, or that Git cannot list`() {
        repository.write("code-slop.toml", "[tests]\n")
        repository.write(".gitignore", "*.csv\n")
        repository.write(".gitattributes", "*.bin filter=lost\n")
        repository.write("a.bin", "x\n")
        repository.commit()
        start()
        repository.write(baseline, entry(1))
        val ignored = endTurn()

        repository.git("config", "filter.lost.required", "true")
        repository.git("config", "filter.lost.clean", "no-such-program")
        repository.write("a.bin", "changed\n")
        val unlisted = endTurn("s-1")
        val again = endTurn("s-1")

        repository.git("checkout", "-q", "--orphan", "new")
        repository.git("rm", "-rqf", "--cached", ".")
        start("s-2")
        repository.git("add", "-f", baseline)
        val staged = endTurn("s-2")

        assertThat(listOf(unlisted, again).map { it.rows.count { row -> row.second == "failed-git-call" } })
            .containsOnly(1)
        assertThat(listOf(ignored, again, staged)).allSatisfy {
            assertThat(it.code).isEqualTo(CheckResult.EXIT_ISSUES)
            assertThat(it.rows).startsWith(blockHeading, baseline to "raised-baseline-count")
        }
    }

    @Test
    fun `blocks on a deleted configuration that Git cannot list`() {
        repository.write("code-slop.toml", "[tests]\nbaseline = \"counts.csv\"\n")
        repository.write("counts.csv", entry(1))
        repository.write(".gitattributes", "*.bin filter=lost\n")
        repository.write("a.bin", "x\n")
        repository.commit()
        start()
        repository.git("config", "filter.lost.required", "true")
        repository.git("config", "filter.lost.clean", "no-such-program")
        repository.write("a.bin", "changed\n")
        Files.delete(repository.root.resolve("code-slop.toml"))

        val result = endTurn()

        assertThat(result.code).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(result.rows).startsWith(blockHeading, "code-slop.toml" to "moved-baseline")
    }

    @Test
    fun `only shows a finding from before the start whose path is a folder or a file that equals HEAD`() {
        repository
            .write(
                "code-slop.toml",
                "[tests]\nexclude = [\"x/**\"]\nbaseline = \"old.csv\"\n[hook]\nstop-texts = true\n"
            )
        repository.write("docs/adr/template.md", "# Title\n\n## Status\n")
        repository.write("docs/adr/001-a.md", "# A\n\n## Status\n")
        repository.write("old.csv", entry(1))
        repository.commit()
        repository.write("docs/adr/003-c.md", "# C\n\n## Status\n")
        repository.write(own, "class OwnTest\n")
        start()

        val before = endTurn()
        repository.write("docs/adr/004-d.md", "# D\n\n## Status\n")
        val after = endTurn()

        assertThat(before.code).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(before.rows)
            .contains(otherHeading, "code-slop.toml" to "exclusion-without-reason", "docs/adr" to "skipped-adr-number")
        assertThat(after.code).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(after.rows)
            .startsWith(blockHeading, "docs/adr/004-d.md" to "missing-status", "docs/adr" to "skipped-adr-number")
    }

    @Test
    fun `only shows a baseline that moved before the start, and blocks when the session moves it`() {
        repository.write("code-slop.toml", "[tests]\nbaseline = \"old.csv\"\n")
        repository.write("old.csv", entry(1))
        repository.commit()
        repository.write("code-slop.toml", "[tests]\nbaseline = \"new.csv\"\n")
        start()

        val before = endTurn()
        start("s-2")
        repository.write("code-slop.toml", "[tests]\nbaseline = \"next.csv\"\n")
        val after = endTurn("s-2")

        assertThat(before.code).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(before.rows).contains(otherHeading, "code-slop.toml" to "moved-baseline")
        assertThat(after.code).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(after.rows).startsWith(blockHeading, "code-slop.toml" to "moved-baseline")
    }

    @Test
    fun `blocks again after a fix although a malformed line of the baseline moved`() {
        start()
        repository.write(baseline, "rule,file,count\nno entry\n")
        repository.write(own, sleepy(10))

        val first = endTurn()
        repository.write(baseline, "rule,file,count\n\nno entry\n")
        repository.write(own, sleepy())
        val second = endTurn()

        assertThat(first.rows).contains(blockHeading, "$baseline:2" to "malformed-baseline", "$own:6" to "fixed-wait")
        assertThat(second.code).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(second.rows).startsWith(blockHeading, "$baseline:3" to "malformed-baseline")
    }

    @Test
    fun `counts the findings of two worktrees together, and stops when no finding is gone in either`() {
        val linked = work.resolve("linked")
        repository.write("code-slop.toml", "[hook]\nreview-documents = true\n")
        repository.commit()
        repository.git("worktree", "add", "-q", "--detach", linked.toString())
        Files.createDirectories(linked.resolve(own).parent)
        Files.writeString(linked.resolve(other), sleepy(10))
        val roots = arrayOf("--root", "${repository.root}", "--root", "$linked", "--session", "s-1")
        run("record-changed-files", *roots)
        repository.write(own, sleepy(10, 20))
        Files.writeString(linked.resolve(own), sleepy(10, 20))
        Files.writeString(linked.resolve("new.md"), "# New\n")
        val end = { run("check-changed-files", *roots) }

        val first = end()
        repository.write(own, sleepy(10))
        val later = List(2) { end() }

        assertThat(first.code to first.rows.count { it == "$own:6" to "fixed-wait" })
            .isEqualTo(CheckResult.EXIT_ISSUES to 2)
        assertThat(first.rows).containsSubsequence(blockHeading, blockHeading, otherHeading, "$other:6" to "fixed-wait")
        assertThat((listOf(first) + later).map { it.rows.count { row -> row.first == "new.md" } })
            .containsExactly(1, 0, 0)
        assertThat(later.map { it.code }).containsExactly(CheckResult.EXIT_ISSUES, CheckResult.EXIT_CLEAN)
        assertThat(later.last().rows.filter { it == remainingHeading }).hasSize(2)
    }

    @Test
    fun `records and checks a worktree beside another one with a wrong setting`() {
        val linked = work.resolve("linked")
        repository.git("worktree", "add", "-q", "-b", "linked", "$linked")
        repository.write(other, sleepy(10))
        Files.writeString(linked.resolve("code-slop.toml"), "[tests]\ninclude = 1\n[hook]\nstop = 1\n")
        for (args in listOf(listOf("add", "-A"), listOf("commit", "-qm", "x"))) {
            repository.git("-C", "$linked", *args.toTypedArray())
        }
        val roots = arrayOf("--root", "${repository.root}", "--root", "$linked", "--session", "s-1")

        val started = run("record-changed-files", *roots)
        val unchanged = run("check-changed-files", *roots)
        repository.write(own, sleepy(10))
        val ended = run("check-changed-files", *roots)

        val wrong = "${linked.toRealPath()}" to "invalid-setting"
        assertThat(started).isEqualTo(Run(CheckResult.EXIT_FAILURE, "", listOf(wrong)))
        assertThat(unchanged.code).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(ended.code).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(ended.rows)
            .startsWith(blockHeading, "$own:6" to "fixed-wait")
            .endsWith(otherHeading, "$other:6" to "fixed-wait", wrong)
    }

    @Test
    fun `runs no check when one of two roots is no worktree`() {
        repository.write(own, sleepy(10))
        val outside = Files.createDirectories(work.resolve("outside"))

        val result = run("check-changed-files", "--root", "${repository.root}", "--root", "$outside")

        assertThat(result.code to result.rows.map { it.second })
            .isEqualTo(CheckResult.EXIT_FAILURE to listOf("failed-git-call"))
    }

    @Test
    fun `asks only about a new Markdown file that changed after the start`() {
        repository.write("code-slop.toml", "[hook]\nreview-documents = true\n")
        repository.commit()
        repository.write("PLAN.md", "# Plan\n")
        start()

        val before = endTurn()
        repository.write("NOTES.md", "# Notes\n")
        val after = endTurn()

        assertThat(before).isEqualTo(Run(CheckResult.EXIT_CLEAN, "", emptyList()))
        assertThat(after.code).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(after.rows)
            .containsExactly(blockHeading, "NOTES.md" to "new-markdown-file", null to "advice")
    }

    @Test
    fun `counts a file as changed that the command could not read at the start`() {
        val file = repository.write(other, sleepy(10))
        Files.setPosixFilePermissions(file, emptySet())
        val started = start()
        repository.git("config", "core.fileMode", "false")
        file.toFile().setReadable(true)

        val result = endTurn()

        assertThat(started.code).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(result.code).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(result.rows).startsWith(blockHeading, "$other:6" to "fixed-wait")
    }

    @Test
    fun `gives a row for each list of files that Git cannot read, and keeps the incomplete state of the session`() {
        repository.write(other, sleepy(10))
        val index = repository.root.resolve(".git/index")
        val valid = Files.readAllBytes(index)
        Files.writeString(index, "damaged\n")

        val failed = start()
        Files.write(index, valid)
        val again = start()
        val result = endTurn()

        assertThat(failed.code).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(failed.rows)
            .containsExactly("code-slop" to "failed-git-call", "code-slop" to "failed-git-call")
        assertThat(again.code).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(result.code).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(result.rows).startsWith(blockHeading, "$other:6" to "fixed-wait")
    }

    @Test
    fun `refuses a call without a session with exit code 2`() {
        val result = run("record-changed-files")

        assertThat(result.code).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(result.rows).containsExactly("code-slop record-changed-files" to "usage-error")
    }
}

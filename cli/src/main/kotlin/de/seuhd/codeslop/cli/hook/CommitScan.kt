package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.UsageException
import de.seuhd.codeslop.cli.check.Check
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.CheckTarget
import de.seuhd.codeslop.cli.check.Issue
import de.seuhd.codeslop.cli.check.row
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.tests.Scanner
import de.seuhd.codeslop.cli.tests.SuppressionExample
import de.seuhd.codeslop.cli.tests.TestScanCheck
import de.seuhd.codeslop.cli.tests.Weakening
import de.seuhd.codeslop.cli.util.Git
import de.seuhd.codeslop.cli.util.GitTree
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path

/**
 * `scan-commit-tests <commit>`, which the Git hook `post-commit` runs, scans the test files that the commit adds or
 * changes against its first parent, which for a merge are the files that it brings in, and compares them with that
 * parent (`workaround`). It reads them from the working tree, and a note names those that differ from the commit. When
 * the commit changes the baseline or a configuration file, the check of `check-baseline` compares the baseline with
 * the parent (ADR 008). The checks read the configuration of the parent, so that no commit changes its own checks.
 */
class CommitScan(
    private val root: Path,
    private val tests: Check = TestScanCheck()
) {
    /** The findings of the commit [commit] in the worktree [root]. A revision that names no commit is a usage error. */
    fun check(commit: String): CheckResult {
        Git.run(root, "rev-parse", "-q", "--verify", "$commit^{commit}")
            ?: throw UsageException("$commit names no commit of the repository", kind = UNKNOWN_COMMIT)
        val parent = "$commit^"
        val first = Git.run(root, "rev-parse", "-q", "--verify", parent) == null
        val config = ReviewRequirement.config(root, if (first) commit else parent)
        val files = Git.commitFiles(root, commit)
        val deleted = Git.commitFiles(root, commit, "D")
        val scan = tests.runSafely(root, config, CheckTarget.Commits("$commit^!"))
        // ADR-034 a file of the commit that the working tree lacks is not one that the commit deletes
        val present = files.filter { Files.exists(root.resolve(it), LinkOption.NOFOLLOW_LINKS) }
        val weakenings = weakening(root, config, GitTree(root, parent), present + deleted)
        val issues = (scan + weakenings).copy(failures = emptyList())
        val allow = SuppressionExample(config).directive()
        // ADR-005 a suppression comment covers a finding of a rule of the scan, but no finding of the comparison with
        // the parent, and a comment cannot help the scan read a file
        val advice = row(ADVICE, "Fix the tests and amend the commit, or allow a justified finding: $allow.")
        val unread = row(ADVICE, UNREADABLE).takeIf { scan.failures.any { "[${Scanner.UNREADABLE}] " in it } }
        val baseline = guarded(root, config, parent, files + deleted)
        return issues.withAdvice(advice.takeIf { issues.issues.any(Issue::suppressible) }) +
            CheckResult(failures = scan.failures + weakenings.failures).blocking().withAdvice(unread) + baseline +
            CheckResult(
                notes = Weakening.advice(weakenings.issues) + listOfNotNull(different(commit, files, config)),
                failures = unusable(root, config, if (first) commit else parent)
            )
    }

    private fun different(
        commit: String,
        files: List<String>,
        config: Config
    ): String? {
        val changed = Git.paths(root, "diff", "-z", "--name-only", "--no-renames", "--diff-filter=d", commit, "--")
        val read = Scanner(root, config).files.scanned(files.intersect(changed.orEmpty().toSet()).toList())
        return row(DIFFERENT, "$WORKING_TREE ${read.joinToString()}").takeIf { read.isNotEmpty() }
    }

    private fun CheckResult.withAdvice(advice: String?): CheckResult =
        if (issues.isEmpty() || advice == null) this else copy(notes = notes + advice)

    private companion object {
        const val ADVICE = "advice"
        const val UNKNOWN_COMMIT = "unknown-commit"
        const val DIFFERENT = "different-working-tree"
        const val WORKING_TREE =
            "The scan reads the files of the commit from the working tree, so its findings can differ from those of " +
                "the commit. These files have another content there:"
        const val UNREADABLE =
            "The test scan reads only a regular file of the working tree that code-slop may open. Make each test " +
                "file that it cannot read such a file and amend the commit, or leave the file out of the scan with " +
                "a glob of [tests] exclude."
    }
}

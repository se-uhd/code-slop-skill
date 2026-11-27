package de.seuhd.codeslop.cli.checks

import de.seuhd.codeslop.cli.check.Check
import de.seuhd.codeslop.cli.check.CheckRequest
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.CheckTarget
import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.checks.commit.CommitFormat
import de.seuhd.codeslop.cli.checks.commit.CommitMessage
import de.seuhd.codeslop.cli.util.Git
import java.nio.file.Files
import java.nio.file.Path

/**
 * Checks commit messages against the [CommitFormat] of the table `[commit]`: the message file of the commit-msg hook,
 * or each commit of a revision range except merges and the commits of the authors in `skip-authors`.
 */
class CommitCheck : Check {
    override val name = "check-commit"

    override fun check(request: CheckRequest): CheckResult {
        val format = CommitFormat.from(request.config.table("commit"))
        val result =
            when (val target = request.target) {
                is CheckTarget.MessageFile -> checkFile(request.root, target.path, format)
                is CheckTarget.Commits -> checkRange(request.root, target.range, format)
                is CheckTarget.Files -> CheckResult(failures = listOf("$name needs --range <range> or --message-file <file>."))
            }
        return if (result.violations.isEmpty()) result else result + CheckResult(notes = advice(format))
    }

    private fun checkFile(
        root: Path,
        file: Path,
        format: CommitFormat,
    ): CheckResult {
        if (!Files.isReadable(file) || Files.isDirectory(file)) {
            return CheckResult(failures = listOf("Cannot read the message file $file."))
        }
        if (!format.checkMerges && Git.run(root, "rev-parse", "-q", "--verify", "MERGE_HEAD") != null) {
            return CheckResult()
        }
        val text = Files.readString(file)
        return CheckResult(CommitMessage(format).check(text, fromFile = true).map { Violation(MESSAGE_LABEL, null, it) })
    }

    private fun checkRange(
        root: Path,
        range: String,
        format: CommitFormat,
    ): CheckResult {
        if (range.startsWith("-")) return CheckResult(failures = listOf("The range $range is not a revision range."))
        val log =
            Git.run(root, "log", "--no-merges", "-z", "--format=%H%n%ae%n%B", range, "--")
                ?: return CheckResult(failures = listOf("git log $range failed in $root."))
        val checker = CommitMessage(format)
        val violations =
            log.split('\u0000').filter { it.isNotEmpty() }.flatMap { record ->
                val (sha, email, message) = record.split('\n', limit = 3) + listOf("", "")
                if (format.skips(email)) {
                    emptyList()
                } else {
                    checker.check(message, fromFile = false).map { Violation("commit ${sha.take(SHORT_SHA)}", null, it) }
                }
            }
        return CheckResult(violations)
    }

    private fun advice(format: CommitFormat): List<String> =
        listOfNotNull(format.advice) + format.example.map { "  $it" }

    private companion object {
        const val MESSAGE_LABEL = "commit message"
        const val SHORT_SHA = 7
    }
}

package de.seuhd.codeslop.cli.checks

import de.seuhd.codeslop.cli.check.Check
import de.seuhd.codeslop.cli.check.CheckRequest
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.CheckTarget
import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.checks.commit.CommitFormat
import de.seuhd.codeslop.cli.checks.commit.CommitMessage
import de.seuhd.codeslop.cli.util.Git
import de.seuhd.codeslop.cli.writing.Sources
import de.seuhd.codeslop.cli.writing.TextKind
import de.seuhd.codeslop.cli.writing.WritingChecks
import java.nio.file.Files
import java.nio.file.Path

/**
 * Checks commit messages against the [CommitFormat] of the table `[commit]`: the message file of the commit-msg hook,
 * or each commit of a revision range except merges and the commits of the authors in `skip-authors`.
 */
class CommitCheck : Check {
    override val name = "check-commit"

    override fun check(request: CheckRequest): CheckResult {
        val format = CommitFormat.from(request.config.table("commit")).withScopesOf(request.root)
        val writing = WritingChecks(request.config, request.root)
        if (writing.problems.isNotEmpty()) return CheckResult(failures = writing.problems)
        val result =
            when (val target = request.target) {
                is CheckTarget.MessageFile -> {
                    checkFile(request.root, target.path, format, writing)
                }

                is CheckTarget.Commits -> {
                    checkRange(request.root, target.range, format, writing)
                }

                is CheckTarget.Files -> {
                    CheckResult(
                        failures = listOf("$name needs --range <range> or --message-file <file>.")
                    )
                }
            }
        return if (result.violations.isEmpty()) result else result + CheckResult(notes = advice(format))
    }

    private fun checkFile(
        root: Path,
        file: Path,
        format: CommitFormat,
        writing: WritingChecks
    ): CheckResult =
        when {
            !Files.isReadable(file) || Files.isDirectory(file) -> {
                CheckResult(failures = listOf("Cannot read the message file $file."))
            }

            !format.checkMerges && Git.run(root, "rev-parse", "-q", "--verify", "MERGE_HEAD") != null -> {
                CheckResult()
            }

            else -> {
                val text = String(Files.readAllBytes(file), Charsets.UTF_8)
                val violations = CommitMessage(format).check(text, fromFile = true)
                CheckResult(violations.map { Violation(MESSAGE_LABEL, null, it) } + prose(writing, MESSAGE_LABEL, text))
            }
        }

    private fun checkRange(
        root: Path,
        range: String,
        format: CommitFormat,
        writing: WritingChecks
    ): CheckResult {
        val log =
            (if (range.startsWith("-")) null else Git.run(root, "log", "--no-merges", "-z", FORMAT, range, "--"))
                ?: return CheckResult(failures = listOf("git log $range failed in $root."))
        val checker = CommitMessage(format)
        val violations =
            log.split('\u0000').filter { it.isNotEmpty() }.flatMap { record ->
                val (sha, email, message) = record.split('\n', limit = 3) + listOf("", "")
                val label = "commit ${sha.take(SHORT_SHA)}"
                if (format.skips(email)) {
                    emptyList()
                } else {
                    checker.check(message, fromFile = false).map { Violation(label, null, it) } +
                        prose(writing, label, message)
                }
            }
        return CheckResult(violations)
    }

    /** The violations of the writing rules of commit messages, when the repository opts in to them. */
    private fun prose(
        writing: WritingChecks,
        label: String,
        message: String
    ): List<Violation> =
        if (writing.applies(TextKind.COMMIT, label)) {
            writing.violations(Sources.commit(label, message), withLine = false)
        } else {
            emptyList()
        }

    private fun advice(format: CommitFormat): List<String> =
        listOfNotNull(format.advice) + format.example.map { "  $it" }

    private companion object {
        const val MESSAGE_LABEL = "commit message"
        const val SHORT_SHA = 7
        const val FORMAT = "--format=%H%n%ae%n%B"
    }
}

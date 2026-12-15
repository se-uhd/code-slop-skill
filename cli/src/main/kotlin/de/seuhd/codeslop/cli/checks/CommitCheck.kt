package de.seuhd.codeslop.cli.checks

import de.seuhd.codeslop.cli.check.Check
import de.seuhd.codeslop.cli.check.CheckRequest
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.CheckTarget
import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.checks.commit.CommitFormat
import de.seuhd.codeslop.cli.checks.commit.CommitMessage
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.util.Git
import de.seuhd.codeslop.cli.writing.Sources
import de.seuhd.codeslop.cli.writing.TextKind
import de.seuhd.codeslop.cli.writing.WritingChecks
import java.nio.file.Files
import java.nio.file.Path

/**
 * Checks commit messages against the [CommitFormat] of the table `[commit]` and the writing rules of the kind `commit`.
 * It reads the message file of the commit-msg hook, or each commit of a revision range except merges and the commits by
 * authors in `skip-authors`. Without the table, it skips the format, and without the table and the kind, it checks
 * nothing.
 */
class CommitCheck : Check {
    override val name = "check-commit"

    override fun check(request: CheckRequest): CheckResult {
        val chosen = chosen(request)
        val writing = WritingChecks(request.config, request.root)
        return when {
            chosen.isFailure -> CheckResult(failures = listOf(chosen.exceptionOrNull()?.message.orEmpty()))
            writing.problems.isNotEmpty() -> CheckResult(failures = writing.problems)
            chosen.getOrNull() == null && TextKind.COMMIT !in writing.kinds -> CheckResult(notes = listOf(NOTHING))
            else -> check(request, Format(chosen.getOrNull()), writing)
        }
    }

    private fun chosen(request: CheckRequest): Result<CommitFormat?> =
        try {
            val chosen = CommitFormat.chosen(request.config)
            Result.success(
                if (chosen) CommitFormat.from(request.config.table("commit")).withScopesOf(request.root) else null
            )
        } catch (e: IllegalArgumentException) {
            Result.failure(e)
        }

    private fun check(
        request: CheckRequest,
        format: Format,
        writing: WritingChecks
    ): CheckResult {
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
        return if (result.violations.isEmpty()) result else result + CheckResult(notes = advice(format.chosen))
    }

    private class Format(
        val chosen: CommitFormat?
    ) {
        val settings = chosen ?: CommitFormat()

        fun check(
            text: String,
            fromFile: Boolean
        ): List<String> = chosen?.let { CommitMessage(it).check(text, fromFile) }.orEmpty()
    }

    private fun checkFile(
        root: Path,
        file: Path,
        format: Format,
        writing: WritingChecks
    ): CheckResult =
        when {
            !Files.isReadable(file) || Files.isDirectory(file) -> {
                CheckResult(failures = listOf("Cannot read the message file $file."))
            }

            !format.settings.checkMerges && Git.run(root, "rev-parse", "-q", "--verify", "MERGE_HEAD") != null -> {
                CheckResult()
            }

            else -> {
                val text = String(Files.readAllBytes(file), Charsets.UTF_8)
                val violations = format.check(text, fromFile = true)
                CheckResult(violations.map { Violation(MESSAGE_LABEL, null, it) } + prose(writing, MESSAGE_LABEL, text))
            }
        }

    private fun checkRange(
        root: Path,
        range: String,
        format: Format,
        writing: WritingChecks
    ): CheckResult {
        val log =
            (if (range.startsWith("-")) null else Git.run(root, "log", "--no-merges", "-z", FORMAT, range, "--"))
                ?: return CheckResult(failures = listOf("git log $range failed in $root."))
        val violations =
            log.split('\u0000').filter { it.isNotEmpty() }.flatMap { record ->
                val (sha, email, message) = record.split('\n', limit = 3) + listOf("", "")
                val label = "commit ${sha.take(SHORT_SHA)}"
                if (format.settings.skips(email)) {
                    emptyList()
                } else {
                    format.check(message, fromFile = false).map { Violation(label, null, it) } +
                        prose(writing, label, message)
                }
            }
        return CheckResult(violations)
    }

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

    private fun advice(format: CommitFormat?): List<String> =
        listOfNotNull(format?.advice) + format?.example.orEmpty().map { "  $it" }

    companion object {
        /** Whether [config] gives the check anything to check: a table `[commit]`, or `commit` in `[writing] kinds`. */
        fun configured(config: Config): Boolean =
            CommitFormat.chosen(config) || TextKind.COMMIT.key in config.strings("writing.kinds").orEmpty()

        private const val NOTHING =
            "check-commit checks nothing, because code-slop.toml has no table [commit] and [writing] kinds does not " +
                "name commit."
        private const val MESSAGE_LABEL = "commit message"
        private const val SHORT_SHA = 7
        private const val FORMAT = "--format=%H%n%ae%n%B"
    }
}

package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.Options
import de.seuhd.codeslop.cli.Terminal
import de.seuhd.codeslop.cli.UsageException
import de.seuhd.codeslop.cli.check.CheckResult
import java.nio.file.Path

/** The command `review-record` of ADR 016. */
object ReviewCommands {
    /**
     * `review-record --report <path> --base <commit> --head <commit or worktree> --kind <kind> [--previous <id>]`
     * prints the ID of the new record. `--accepted <id> <finding> <reason>` and `--fixed <id> <finding> <commit>`
     * change the state of a finding.
     */
    fun record(
        terminal: Terminal,
        args: List<String>,
        env: Map<String, String> = System.getenv()
    ): Int {
        val options = Options.parse(args, valued = RECORD_OPTIONS)
        val recorder = Recorder(terminal.root(options), env)
        val result =
            change(recorder, options)
                ?: recorder.record(review(options)).also { outcome -> outcome.id?.let(terminal.out::println) }.result
        result.violations.forEach { terminal.err.println(it) }
        result.failures.forEach { terminal.err.println(it) }
        result.notes.forEach { terminal.err.println(it) }
        return result.exitCode
    }

    private fun review(options: Options): RecordWriter.Review =
        RecordWriter.Review(
            report = options.value("--report") ?: throw UsageException("--report names the report"),
            base = options.value("--base") ?: throw UsageException("--base names the base commit, or empty"),
            head = options.value("--head") ?: throw UsageException("--head names the head commit, or worktree"),
            kind = options.value("--kind") ?: throw UsageException("--kind is full, short, or verify"),
            previous = options.value("--previous")
        )

    private fun change(
        recorder: Recorder,
        options: Options
    ): CheckResult? {
        val accepted = options.value("--accepted")
        val fixed = options.value("--fixed")
        val finding = { options.positional.firstOrNull() ?: throw UsageException("name the finding, such as F1") }
        return when {
            accepted != null -> {
                recorder.accept(accepted, finding(), options.positional.drop(1).joinToString(" "))
            }

            fixed != null -> {
                recorder.fix(
                    fixed,
                    finding(),
                    options.positional.getOrNull(1) ?: throw UsageException(FIXED)
                )
            }

            else -> {
                null
            }
        }
    }

    private val RECORD_OPTIONS =
        setOf("--root", "--report", "--base", "--head", "--kind", "--previous", "--accepted", "--fixed")
    private const val FIXED = "--fixed <record> <finding> <commit> names the commit of the fix"
}

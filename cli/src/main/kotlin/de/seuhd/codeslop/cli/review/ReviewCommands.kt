package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.Command
import de.seuhd.codeslop.cli.Options
import de.seuhd.codeslop.cli.Terminal
import de.seuhd.codeslop.cli.Terminal.Companion.ROOT
import de.seuhd.codeslop.cli.UsageException
import de.seuhd.codeslop.cli.check.row
import de.seuhd.codeslop.cli.hook.HookCommands

/** The commands that write and read review records (ADR 009). */
object ReviewCommands {
    /** The commands, in the order of the usage. */
    val COMMANDS: List<Command> =
        listOf(
            Command(
                "write-review-record",
                "--report <path> --base <commit> --head <commit|worktree>\n--type full [--previous <record>] | " +
                    "--type short | --type follow-up --previous <record>",
                "record a review, with the status of each finding of the record that --previous names, and print the " +
                    "ID of the new record",
                options = false,
                run = ::writeReviewRecord
            ),
            Command(
                "show-review-plan",
                "--base <commit> --head <commit|worktree> [--previous <record>]",
                "print the plan of a review of a change, after the record that --previous names",
                options = false,
                run = ::showReviewPlan
            ),
            Command(
                "check-push",
                "<remote> <url> < <refs> | <base>..<head>",
                "check that a review record covers each ref of a push, as the pre-push hook passes them, or the " +
                    "head of a range",
                options = false,
                run = { terminal, args -> PushCheckCommands.checkPush(terminal, args) }
            )
        )

    /**
     * `write-review-record --report <path> --base <commit> --head <commit or worktree> --type <type> [--previous
     * <record>]` records a review and prints the row `[record-id] <ID>` of the new record (ADR 027).
     */
    fun writeReviewRecord(
        terminal: Terminal,
        args: List<String>
    ): Int {
        val options = Options.parse(args, valued = RECORD_OPTIONS).withoutArguments("write-review-record")
        val recorder = Recorder(terminal.root(options))
        val outcome = recorder.record(review(options))
        outcome.id?.let { terminal.out.println(row(RECORD_ID, it)) }
        return HookCommands.report(terminal, outcome.result)
    }

    /**
     * `show-review-plan --base <commit> --head <commit or worktree> [--previous <record>]` prints the plan of a review,
     * with the changed lines that `write-review-record` counts for a review after the record of `--previous`.
     */
    fun showReviewPlan(
        terminal: Terminal,
        args: List<String>
    ): Int {
        val valued = setOf(ROOT, BASE, HEAD, PREVIOUS)
        val options = Options.parse(args, valued = valued).withoutArguments("show-review-plan")
        val base = options.value(BASE) ?: throw UsageException("$BASE names the base commit, or empty")
        val head = options.value(HEAD) ?: throw UsageException("$HEAD names the head commit, or worktree")
        val plan = Recorder(terminal.root(options)).plan(base, head, options.value(PREVIOUS))
        plan.lines.forEach(terminal.out::println)
        return HookCommands.report(terminal, plan.result)
    }

    private fun review(options: Options): RecordWriter.Review =
        RecordWriter.Review(
            report = options.value("--report") ?: throw UsageException("--report names the report"),
            base = options.value(BASE) ?: throw UsageException("$BASE names the base commit, or empty"),
            head = options.value(HEAD) ?: throw UsageException("$HEAD names the head commit, or worktree"),
            kind = options.value(TYPE) ?: throw UsageException("$TYPE is full, short, or follow-up"),
            previous = options.value(PREVIOUS)
        )

    private const val BASE = "--base"
    private const val HEAD = "--head"
    private const val TYPE = "--type"
    private const val PREVIOUS = "--previous"
    private val RECORD_OPTIONS = setOf(ROOT, "--report", BASE, HEAD, TYPE, PREVIOUS)
    private const val RECORD_ID = "record-id"
}

package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.Options
import de.seuhd.codeslop.cli.Terminal
import de.seuhd.codeslop.cli.UsageException
import de.seuhd.codeslop.cli.check.CheckResult
import java.nio.file.Path

/** The commands `review-record` and `check-review` of ADR 016. */
object ReviewCommands {
    /**
     * `review-record --report <path> --base <commit> --head <commit or worktree> --kind <kind> --run <run id>` prints
     * the ID of the new record, and `--plan` the plan of a review. `--accepted <id> <finding> <reason> [--maintainer]`
     * and `--fixed <id> <finding> <commit>` change a finding.
     */
    fun record(
        terminal: Terminal,
        args: List<String>,
        env: Map<String, String> = System.getenv()
    ): Int {
        val options = Options.parse(args, valued = RECORD_OPTIONS, known = setOf(PLAN, MAINTAINER))
        val recorder = Recorder(terminal.root(options), env)
        val result =
            change(recorder, options)
                ?: plan(recorder, options, terminal)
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
            previous = options.value("--previous"),
            run = options.value("--run") ?: throw UsageException(RUN)
        )

    private fun plan(
        recorder: Recorder,
        options: Options,
        terminal: Terminal
    ): CheckResult? {
        if (!options.flag(PLAN)) return null
        val base = options.value("--base") ?: throw UsageException("--base names the base commit, or empty")
        val head = options.value("--head") ?: throw UsageException("--head names the head commit, or worktree")
        val plan = recorder.plan(base, head)
        plan.lines.forEach(terminal.out::println)
        return plan.result
    }

    private fun change(
        recorder: Recorder,
        options: Options
    ): CheckResult? {
        val accepted = options.value("--accepted")
        val fixed = options.value("--fixed")
        val finding = { options.positional.firstOrNull() ?: throw UsageException("name the finding, such as F1") }
        return when {
            accepted != null -> {
                recorder.accept(
                    accepted,
                    finding(),
                    options.positional.drop(1).joinToString(" "),
                    options.flag(MAINTAINER)
                )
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

    /**
     * `check-review --pre-push <remote> <url>` checks the refs of a push that `pre-push` gets on stdin, and
     * `check-review <base>..<head>` a range. For each ref, it runs the jar that the commit of its configuration pins,
     * when that jar is another one.
     */
    fun check(
        terminal: Terminal,
        args: List<String>,
        env: Map<String, String> = System.getenv()
    ): Int {
        val options = Options.parse(args, valued = setOf("--root", "--pre-push"))
        val root = terminal.root(options)
        return if (options.value("--pre-push") == null) {
            val range = options.positional.singleOrNull()?.takeIf { ".." in it } ?: throw UsageException(RANGE)
            terminal.report(PushCheck(root).range(range))
        } else {
            prePush(terminal, root, options, args, env)
        }
    }

    private fun prePush(
        terminal: Terminal,
        root: Path,
        options: Options,
        args: List<String>,
        env: Map<String, String>
    ): Int {
        val check = PushCheck(root)
        val pinned = PinnedJar(root, env)
        val url =
            options.positional.singleOrNull()
                ?: throw UsageException("--pre-push takes the name and the URL of the remote")
        val updates = PushCheck.Update.parse(terminal.input.readBytes().toString(Charsets.UTF_8))
        if (updates.isEmpty()) return terminal.report(CheckResult(failures = listOf(NO_REFS)))
        val byPin =
            updates.groupBy { update ->
                pinned
                    .stricter(check.remotes.source(update, url).commits)
                    ?.takeUnless { pinned.runs(it) || env[DELEGATED] != null }
            }
        val here = byPin[null]?.let { terminal.report(check.check(it, url)) } ?: CheckResult.EXIT_CLEAN
        val arguments = listOf("--root", root.toString()) + args
        val delegated =
            byPin.mapNotNull { (pin, group) ->
                pin?.let { pinnedCheck(it, group, pinned, arguments, terminal) }
            }
        return (delegated + here).max()
    }

    private fun pinnedCheck(
        pin: PinnedJar.Pin,
        group: List<PushCheck.Update>,
        pinned: PinnedJar,
        args: List<String>,
        terminal: Terminal
    ): Int {
        val refs = group.joinToString { it.remoteRef }
        val input = group.joinToString("") { "${it.localRef} ${it.local} ${it.remoteRef} ${it.remote}\n" }
        return if (PinnedJar.checks(pin)) {
            pinned.jar(pin)?.let { delegate(it, args, input, terminal) } ?: terminal.report(notInstalled(pin))
        } else {
            terminal.report(CheckResult(notes = listOf(unchecked(pin, refs))))
        }
    }

    private fun delegate(
        jar: Path,
        args: List<String>,
        input: String,
        terminal: Terminal
    ): Int {
        terminal.err.println("code-slop: the check runs with the jar of code-slop that the commit of the remote pins.")
        val java =
            ProcessHandle
                .current()
                .info()
                .command()
                .orElse("java")
        val process =
            ProcessBuilder(listOf(java, "-jar", jar.toString(), "check-review") + args)
                .redirectOutput(ProcessBuilder.Redirect.INHERIT)
                .redirectError(ProcessBuilder.Redirect.INHERIT)
                .also { it.environment()[DELEGATED] = "1" }
                .start()
        process.outputStream.use { it.write(input.toByteArray()) }
        return process.waitFor()
    }

    private fun notInstalled(pin: PinnedJar.Pin): CheckResult =
        CheckResult(
            failures =
                listOf(
                    "The commit of the remote pins code-slop ${pin.version}, whose jar is not installed, so the " +
                        "check did not run. Install it with mise, such as in a checkout of that commit with mise " +
                        "install."
                )
        )

    private fun unchecked(
        pin: PinnedJar.Pin,
        refs: String
    ): String =
        "code-slop: the commit of the remote pins code-slop ${pin.version}, before ${PinnedJar.FIRST_CHECK_REVIEW}, " +
            "the first release with check-review, so the push of $refs is not checked."

    private val RECORD_OPTIONS =
        setOf("--root", "--report", "--base", "--head", "--kind", "--previous", "--run", "--accepted", "--fixed")
    private const val PLAN = "--plan"
    private const val NO_REFS =
        "check-review --pre-push got no ref on its standard input, which Git gives each pre-push with a line " +
            "for each pushed ref, so the check refuses the push. An own hook that reads the standard input " +
            "before it calls the hook of code-slop, such as git lfs pre-push, uses it up: Save the input " +
            "first, and give it to both."
    private const val MAINTAINER = "--maintainer"
    private const val RUN = "--run names the run ID of the review, which the line of the run of each brief names"

    private const val DELEGATED = "CODE_SLOP_DELEGATED"
    private const val FIXED = "--fixed <record> <finding> <commit> names the commit of the fix"
    private const val RANGE = "check-review takes --pre-push <remote> <url> with the refs on stdin, or <base>..<head>"
}

package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.Options
import de.seuhd.codeslop.cli.Terminal
import de.seuhd.codeslop.cli.Terminal.Companion.ROOT
import de.seuhd.codeslop.cli.UsageException
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.row
import java.nio.file.Path

/** The command that checks that review records cover a push or a range (ADR 009). */
object PushCheckCommands {
    /**
     * `check-push <remote> <url>` checks the refs of a push that the hook `pre-push` reads on stdin. For each ref, it
     * runs the jar that the remote commit pins when that jar differs from the running one. `check-push <base>..<head>`
     * checks that a review record covers the head of a range (ADR 027), with the running jar.
     */
    fun checkPush(
        terminal: Terminal,
        args: List<String>,
        env: Map<String, String> = System.getenv()
    ): Int {
        val options = Options.parse(args, valued = setOf(ROOT))
        val range = options.positional.singleOrNull()
        return when {
            range == null -> push(terminal, options, args, env)
            ".." in range -> terminal.report(PushCheck(terminal.root(options)).range(range))
            else -> throw UsageException(FORMS)
        }
    }

    private fun push(
        terminal: Terminal,
        options: Options,
        args: List<String>,
        env: Map<String, String>
    ): Int {
        val root = terminal.root(options)
        val check = PushCheck(root)
        val pinned = PinnedJar(root, env)
        val url = options.positional.takeIf { it.size == 2 }?.last() ?: throw UsageException(FORMS)
        val updates = PushCheck.Update.parse(terminal.input.readBytes().toString(Charsets.UTF_8))
        if (updates.isEmpty()) return terminal.report(CheckResult(failures = listOf(row(NO_REFS_KIND, NO_REFS))))
        val byPin =
            updates.groupBy { update ->
                pinned
                    .stricter(check.remotes.source(update, url).commits)
                    ?.takeUnless { pinned.runs(it) || env[DELEGATED] != null }
            }
        val here = byPin[null]?.let { terminal.report(check.check(it, url)) } ?: CheckResult.EXIT_CLEAN
        val arguments = listOf(ROOT, root.toString()) + args
        val delegated =
            byPin.mapNotNull { [pin, group] ->
                pin?.let { pinnedCheck(it, group, pinned, arguments, terminal) }
            }
        val codes = delegated + here
        // ADR-017 a finding of one ref outranks a check of another ref that could not run, as in CheckResult
        return codes.firstOrNull { it == CheckResult.EXIT_ISSUES } ?: codes.max()
    }

    private fun pinnedCheck(
        pin: PinnedJar.Pin,
        group: List<PushCheck.Update>,
        pinned: PinnedJar,
        args: List<String>,
        terminal: Terminal
    ): Int {
        val input = group.joinToString("") { "${it.localRef} ${it.local} ${it.remoteRef} ${it.remote}\n" }
        return pinned.jar(pin)?.let { delegate(it, args, input, terminal) } ?: terminal.report(notInstalled(pin))
    }

    private fun delegate(
        jar: Path,
        args: List<String>,
        input: String,
        terminal: Terminal
    ): Int {
        terminal.err.println(row(DELEGATED_KIND, "The check runs with the code-slop jar that the remote commit pins."))
        val java =
            ProcessHandle
                .current()
                .info()
                .command()
                .orElse("java")
        val process =
            ProcessBuilder(listOf(java, "-jar", jar.toString(), "check-push") + args)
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
                    row(
                        MISSING_JAR,
                        "The check did not run, because the jar of code-slop ${pin.version}, which the remote commit " +
                            "pins, is not installed. Install the jar with mise, for example with mise install in the " +
                            "folder of the pin in a checkout of that commit."
                    )
                )
        )

    private const val NO_REFS =
        "The check refuses the push, because check-push did not get a ref on its standard input, " +
            "where Git passes each pre-push hook one line per pushed ref. Another hook that reads the standard " +
            "input before it calls the code-slop hook, such as git lfs pre-push, consumes the input. Save the " +
            "input first, and pass it to both."
    private const val DELEGATED = "CODE_SLOP_DELEGATED"
    private const val NO_REFS_KIND = "push-without-refs"
    private const val DELEGATED_KIND = "delegated-check"
    private const val MISSING_JAR = "missing-pinned-jar"
    private const val FORMS =
        "check-push takes the name and the URL of the remote, with the refs on stdin, or a range <base>..<head>"
}

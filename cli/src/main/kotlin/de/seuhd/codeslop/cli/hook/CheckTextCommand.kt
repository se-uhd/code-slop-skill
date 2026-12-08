package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.Options
import de.seuhd.codeslop.cli.Terminal
import de.seuhd.codeslop.cli.UsageException
import de.seuhd.codeslop.cli.check.CheckResult
import java.nio.file.Files

/** The subcommand `check-text`, which applies the writing rules of a kind of text of a session ([TextRules]). */
object CheckTextCommand {
    /** Checks the files of [args], or stdin without files, as texts of `--kind`, and returns the exit code. */
    fun run(
        terminal: Terminal,
        args: List<String>
    ): Int {
        val options = Options.parse(args, valued = setOf("--root", "--config", "--kind"))
        val key = options.value("--kind")
        val kinds = SessionText.entries.joinToString(", ") { it.key }
        val kind =
            SessionText.entries.firstOrNull { it.key == key }
                ?: throw UsageException("--kind names ${key ?: "no kind"}, and the kinds are $kinds")
        val root = terminal.root(options)
        val texts =
            if (options.positional.isEmpty()) {
                listOf(Text("stdin", terminal.input.readBytes().toString(Charsets.UTF_8)))
            } else {
                options.positional.map {
                    Text(it, Files.readAllBytes(terminal.workingDir.resolve(it)).toString(Charsets.UTF_8))
                }
            }
        val findings = TextRules.bundled.check(root, terminal.config(options, root), kind, texts)
        return terminal.report(
            CheckResult(findings.blocking + findings.deferred, findings.failures, findings.notes.map { it.toString() })
        )
    }
}

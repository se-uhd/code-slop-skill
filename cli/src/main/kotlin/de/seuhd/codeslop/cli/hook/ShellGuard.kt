package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.GitHooksPath
import de.seuhd.codeslop.cli.vendored.VendoredTexts
import java.nio.file.Path

/**
 * Checks a shell command or an edit tool before it runs in a repository that requires review records (ADR 016), with
 * one parse of the line. Refuses writes below `<git-common-dir>/code-slop/` and of the Git configuration files, writes
 * of the guarded keys through `git config`, and `review-record --maintainer`. [PushGuard] decides on pushes.
 * [project] holds the worktrees, [root] is the worktree of the turn, [readConfig] reads the configuration of a
 * worktree, `HOME` of [environment] is the directory of `~`, and [clock] gives the time in nanoseconds.
 */
class ShellGuard(
    private val project: Worktrees,
    private val root: Path,
    readConfig: (Path) -> Config,
    private val environment: Map<String, String> = System.getenv(),
    private val clock: () -> Long = System::nanoTime
) {
    private val home = Posts.home(environment)

    // ADR-016 the guard reads the common Git directory and the configuration of each worktree once
    private val common by lazy { project.commonDir(root) }
    private val configs = HashMap<Path, Config>()
    private val configOf = { tree: Path -> configs.getOrPut(tree) { readConfig(tree) } }

    /**
     * Decides on the shell command or on the files that the edit tool of [event] writes, or returns null when the call
     * may run without asking the user.
     */
    fun decide(event: HookEvent): TextGuard.Decision? =
        runCatching { if (event.tool in EDITS) edited(event) else decided(event) }.getOrElse {
            val reason = "the guard failed with ${it.javaClass.simpleName} on this line"
            Answers.ask(event.client, listOf(reason), event.canAsk)
        }

    // ADR-016 an edit tool writes each of its paths, which the guard checks as the paths that a command writes
    private fun edited(event: HookEvent): TextGuard.Decision? {
        val notebook = (event.input[NOTEBOOK] as? String)?.let { Posts.resolve(event.cwd, it, home) }
        val paths =
            buildList {
                addAll(Commands.editedFiles(event, home))
                addAll(Commands.removedFiles(event, home))
                if (notebook != null) add(notebook)
            }
        val found = Answers()
        GuardedPaths(common, home).checkEdit(paths, found)
        return found.decision(event.client, null, event.canAsk)
    }

    // ADR-016 a PowerShell line that splits into the same words as in bash gets the decision on the bash line. CDPATH
    // of the environment changes where a relative cd goes
    private fun decided(event: HookEvent): TextGuard.Decision? {
        val command = event.command.orEmpty()
        if (event.tool == POWERSHELL && !BASH_READS_ALIKE.matches(command)) return powershell(event, command)
        val files = ShellFiles({ Posts.read(event.cwd, it, home) }, event.cwd, CDPATH in environment, home)
        val deadline = ShellCommands.Deadline(clock = clock)
        val line = ShellCommands.of(command, files, startsOnlyCli = cliScripts { configOf(root) }, deadline = deadline)
        val places = line.commands.map { it.place() }
        val found = Answers()
        checks(line.commands, places, found, deadline)
        line.skipped.forEach { found.ask("the guard skipped part of the line: $it") }
        val push = PushGuard(project, root, configOf, home).decision(command, line, places)
        // ADR-016 a part that the parser cannot follow goes to the user when the line holds what the guard protects.
        // Where PushGuard asks about the line, it names these parts itself
        val decided = push is TextGuard.Decision.Ask || push is TextGuard.Decision.Deny
        if (!decided && ProtectedPaths.NAMES.containsMatchIn(command)) {
            line.unfollowed.distinct().forEach { found.ask("the guard cannot follow the line: $it") }
        }
        return found.decision(event.client, push, event.canAsk)
    }

    // ADR-016 the line goes to the user when its checks end after the deadline of the line
    private fun checks(
        commands: List<ShellLine.Command>,
        places: List<Path?>,
        found: Answers,
        deadline: ShellCommands.Deadline
    ) {
        // ADR-016 the line holds review-record and --maintainer in the words of commands other than git, also in an
        // assignment or a program text. git does not run its words, such as the message of a commit
        val texts = commands.filter { GitCommand.of(it.words) == null }.flatMap { it.words + it.environment }
        if (texts.any { REVIEW_RECORD in it } && texts.any { MAINTAINER in it }) found.refuse(Answers.MAINTAINER)
        val git = GitWrites(GitHooksPath.of(configOf(root)), common, home)
        commands.forEachIndexed { index, run -> git.check(run, places[index], found) }
        GuardedPaths(common, home).check(commands, places, found)
        if (deadline.passed) found.ask(late(deadline))
    }

    // ADR-016 the guard has no reader of PowerShell. A PowerShell line that splits otherwise than in bash goes to the
    // user when it holds a git push or a name of ProtectedPaths. So does one that writes or removes a path that a
    // pattern or a variable gives
    private fun powershell(
        event: HookEvent,
        command: String
    ): TextGuard.Decision? {
        val writes = POWERSHELL_WRITES.containsMatchIn(command) && POWERSHELL_OPEN.containsMatchIn(command)
        val named = ProtectedPaths.NAMES.containsMatchIn(command) || ShellCommands.GIT_PUSH.containsMatchIn(command)
        return if (named || writes) Answers.ask(event.client, listOf(Answers.POWERSHELL), event.canAsk) else null
    }

    companion object {
        /** The shell tools whose commands [decide] checks, as the hook events name them in lowercase. */
        val SHELLS = setOf("bash", "powershell", "monitor")

        /** The edit tools whose paths [decide] checks, as the hook events name them in lowercase. */
        val EDITS = setOf("edit", "write", "multiedit", "notebookedit", "apply_patch")

        private fun late(deadline: ShellCommands.Deadline): String =
            "the guard did not end its checks within ${deadline.seconds} seconds"

        // ADR-016 whether a text is that of the runner or the shell sampler of code-slop, unchanged, which run only the
        // CLI with their arguments. Both texts contain code-slop, so the guard opens the jar for their texts only for a
        // script that contains it
        private fun cliScripts(config: () -> Config): (String) -> Boolean {
            val scripts by lazy { VendoredTexts.cliScripts(config()) }
            return { text -> CODE_SLOP in text && text in scripts }
        }

        private const val MAINTAINER = "--maintainer"
        private const val CODE_SLOP = "code-slop"
        private const val REVIEW_RECORD = "review-record"
        private const val CDPATH = "CDPATH"
        private const val POWERSHELL = "powershell"

        // ADR-016 a line without these characters splits into the same words in bash and in PowerShell
        private val BASH_READS_ALIKE = Regex($$"""[^$`\\@{}()<>&#]*""")
        private val POWERSHELL_WRITES =
            Regex(
                """(?i)(?<![\w-])(?:remove-item|rm|del|erase|ri|rmdir|rd|move-item|mv|mi|move|copy-item|cp|cpi|""" +
                    """copy|set-content|sc|add-content|ac|out-file|new-item|ni|rename-item|ren|rni|clear-content|""" +
                    """clc|tee-object|tee)(?![\w-])|>"""
            )
        private val POWERSHELL_OPEN = Regex("""[*?\[$]""")
        private const val NOTEBOOK = "notebook_path"
    }
}

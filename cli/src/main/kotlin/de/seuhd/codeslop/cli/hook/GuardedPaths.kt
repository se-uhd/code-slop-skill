package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.hook.FolderWords.Change
import de.seuhd.codeslop.cli.hook.FolderWords.Companion.canonical
import de.seuhd.codeslop.cli.hook.FolderWords.Reach
import java.nio.file.Files
import java.nio.file.Path

// ADR-016 checks the files that a command or an edit tool writes, for ShellGuard. Refuses writes below the code-slop
// folder and writes of a Git configuration file (ConfigFiles). Asks about a pattern that can reach the code-slop
// folder, and about an expansion in a line that holds a path that the guard protects (GuardedNames). common is the
// common Git directory, and home is the directory of ~
internal class GuardedPaths(
    common: Path,
    home: String
) {
    private val git = canonical(common)
    private val configs = ConfigFiles(git)

    // ADR-016 the paths that the guard protects besides the folder, for a word in an unknown directory
    private val guarded: (Path) -> Boolean = configs::contains
    private val words = FolderWords(git, home, guarded)
    private val folder = words.folder
    private val finds = FolderFinds(git, words)
    private val names = GuardedNames(words, guarded)

    /** Checks [commands], each in its directory from [places] (null when unknown), and adds the answers to [found]. */
    fun check(
        commands: List<ShellLine.Command>,
        places: List<Path?>,
        found: Answers
    ) {
        val gitDirectoryPrinted = commands.any(::printsGitDirectory)
        val folderPrinted = commands.any(::printsFolder)
        val plain = Change.NONE.copy(gitDirectoryPrinted = gitDirectoryPrinted, folderPrinted = folderPrinted)
        // ADR-016 a line holds a path that the guard protects when it prints the Git directory or the folder, or when
        // it assigns a variable a path that can reach the folder. It also holds one when a word with an expansion
        // names such a path. This matters only for a write to an expansion
        val assigns =
            commands.withIndex().any { (index, command) ->
                assignedValues(command).any { words.reach(it, places[index], written = false, plain) != Reach.NONE }
            }
        val pathNamed =
            gitDirectoryPrinted || folderPrinted || assigns ||
                (commands.any(::expands) && names.named(commands, places, plain))
        val changes = commands.map { change(it, plain, pathNamed) }
        val folderNamed =
            commands.withIndex().any { (index, command) ->
                (!changes[index].operandsExempt && mentions(command)) || command.targets.any(::startsWithFolder)
            }
        commands.forEachIndexed { index, command ->
            val here = places[index]
            inspect(command, here, unresolved(command, here, folderNamed, gitDirectoryPrinted), changes[index], found)
        }
    }

    /**
     * Checks the files [paths] that an edit tool writes, each as the target of a redirection, and adds the answers to
     * [found]. Each path is absolute, so the directory of the edit does not matter.
     */
    fun checkEdit(
        paths: List<Path>,
        found: Answers
    ) {
        val files = ShellFiles({ null })
        paths.forEach { path ->
            val targets = listOf(path.toString())
            val command = ShellLine.Command(emptyList(), null, null, files, targets = targets)
            inspect(command, ROOT, null, Change.NONE, found)
        }
    }

    // ADR-016 a command in an unknown directory may write below code-slop when the target of a directory change behind
    // the unknown directory may be the folder. So may it when a word of a command other than a reader, git, or the CLI
    // contains code-slop, as in make 2> code-slop.log but not in ls plugins/code-slop. The redirection targets of such
    // a command count as its words. A command may also write there when one of its redirection targets is relative and
    // starts with the folder code-slop after any ./ and ../, as in echo x > ../code-slop/x. The target of a directory
    // change may be the folder when it can reach it, or when it is an expansion in a line that prints the Git directory
    private fun unresolved(
        command: ShellLine.Command,
        here: Path?,
        folderNamed: Boolean,
        gitDirectoryPrinted: Boolean
    ): String? {
        val mayBeFolder = { move: ShellDirectories.Move ->
            words.reachesFolder(move.target, move.directory) || (gitDirectoryPrinted && ShellLine.MARK in move.target)
        }
        return when {
            here != null -> null
            command.moves.any(mayBeFolder) -> Answers.LOST_PATTERN
            folderNamed -> Answers.LOST
            else -> null
        }
    }

    // ADR-016 the files that a command writes are its redirection targets and the files that a copy or another command
    // of FileWriters writes, without /dev/null. The checks read a brace list as written
    private fun inspect(
        command: ShellLine.Command,
        here: Path?,
        unresolved: String?,
        change: Change,
        found: Answers
    ) {
        val written = (command.targets + copied(command, here)).filter { it != NULL_DEVICE }
        val (reach, question) = reach(command, written, here, change, unresolved)
        when (reach) {
            Reach.INSIDE -> found.refuse(Answers.FOLDER)
            Reach.MAYBE -> found.ask(question ?: Answers.REACHES_FOLDER)
            Reach.NONE -> Unit
        }
        configs.refusal(command, written) { words.resolve(here, it) }?.let(found::refuse)
    }

    // ADR-016 the files that a copy, a move, dd, tee, a link, or an in-place edit writes, by the table of FileWriters
    private fun copied(
        command: ShellLine.Command,
        here: Path?
    ): List<String> {
        val place = { word: String -> words.resolve(here, word) }
        val run = command.words.dropWhile { ShellLine.ASSIGNMENT.matches(it) }
        // ADR-016 a source that the hook cannot list, such as a new clone, may hold the path to the Git directory
        val ways = (0 until git.nameCount).map { git.subpath(it, git.nameCount).toString() }
        val entries = { word: String -> FileWriters.entries(place(word)) ?: ways }
        return FileWriters.written(run, entries) { place(it)?.let(Files::isDirectory) == true }.map { it.file }
    }

    private fun reach(
        command: ShellLine.Command,
        written: List<String>,
        here: Path?,
        change: Change,
        unresolved: String?
    ): Pair<Reach, String?> {
        val operands = if (change.operandsExempt) emptyList() else command.arguments
        val removed = FileWriters.removed(command)
        val reaches =
            buildList {
                addAll(written.map { words.reach(it, here, written = true, change) })
                addAll(operands.map { words.reach(it, here, written = false, change.copy(deletes = it in removed)) })
                add(finds.reach(operands, here, change.findWrites && findChanges(operands)))
            }
        val unknown = unresolved?.takeIf { !change.operandsExempt || written.isNotEmpty() }
        return when {
            inFolder(command, operands, here, change) || Reach.INSIDE in reaches -> Reach.INSIDE to null
            unknown != null -> Reach.MAYBE to unknown
            Reach.MAYBE in reaches || rsyncDeletes(command, operands, here) -> Reach.MAYBE to null
            else -> Reach.NONE to null
        }
    }

    // ADR-016 rsync --delete removes what its destination holds that the source does not
    private fun rsyncDeletes(
        command: ShellLine.Command,
        operands: List<String>,
        here: Path?
    ): Boolean =
        command.name == "rsync" && operands.any { it.startsWith("--delete") } &&
            operands.lastOrNull { !it.startsWith("-") }?.let { words.ancestor(it, here) } == true

    // ADR-016 a command that runs in the folder writes there, and so does a find that names the folder and deletes or
    // runs commands from a directory above it
    private fun inFolder(
        command: ShellLine.Command,
        operands: List<String>,
        here: Path?,
        change: Change
    ): Boolean =
        (here != null && !change.operandsExempt && canonical(here).startsWith(folder)) ||
            (change.findWrites && mentions(command) && operands.any { words.ancestor(it, here) })

    private companion object {
        // ADR-016 the values that a command assigns to variables, before its name or through a declaration. let
        // assigns only a number, and unset does not assign a value, so neither assigns a path
        private fun assignedValues(command: ShellLine.Command): List<String> {
            val leading = (command.environment + command.words.takeWhile { ShellLine.ASSIGNMENT.matches(it) })
            val declared = if (command.name in ShellCommands.DECLARATIONS) command.arguments else emptyList()
            return (leading + declared).filter { ShellLine.ASSIGNMENT.matches(it) }.map { it.substringAfter('=') }
        }

        // ADR-016 -delete and the output options of find write, and -exec and -ok do unless they run a reader or git
        private fun findChanges(operands: List<String>): Boolean =
            operands.withIndex().any { (index, word) ->
                val run = operands.getOrNull(index + 1)?.substringAfterLast('/').orEmpty()
                val reads = run == GIT || FileReaders.reads(run, operands.drop(index + 2))
                word in FIND_WRITES && (word !in FIND_RUNS || !reads)
            }

        private fun change(
            command: ShellLine.Command,
            plain: Change,
            pathNamed: Boolean
        ): Change {
            val name = command.name
            val findWrites = name == FIND && command.arguments.any { it in FIND_WRITES }
            return plain.copy(
                operandsExempt = operandsExempt(command, findWrites),
                changesOperands = FileWriters.changesOperands(command) || findWrites,
                findWrites = findWrites,
                pathNamed = pathNamed
            )
        }

        private fun expands(command: ShellLine.Command): Boolean =
            (command.words + command.targets).any { ShellLine.MARK in it }

        // ADR-016 git rev-parse --git-path code-slop[/...] prints a path in the folder
        private fun printsFolder(command: ShellLine.Command): Boolean {
            val git = GitCommand.of(command.words)
            return git?.subcommand == "rev-parse" &&
                git.arguments.zipWithNext().any { (a, b) ->
                    a == "--git-path" && (b == Session.FOLDER || b.startsWith(Session.FOLDER + "/"))
                }
        }

        private fun mentions(command: ShellLine.Command): Boolean =
            buildList {
                addAll(command.words)
                addAll(command.targets)
                addAll(command.environment)
            }.any { ProtectedPaths.FOLDER in it }

        private fun startsWithFolder(target: String): Boolean {
            val names = target.split('/').filter { it.isNotEmpty() }.dropWhile { it == "." || it == ".." }
            return !target.startsWith('/') && names.firstOrNull() == ProtectedPaths.FOLDER
        }

        private fun printsGitDirectory(command: ShellLine.Command): Boolean {
            val git = GitCommand.of(command.words)
            return git?.subcommand == "rev-parse" && git.arguments.any { it in GIT_DIRECTORIES }
        }

        // ADR-016 the checks skip the operands of a reader of FileWriters, of git, and of a call of the CLI, and the
        // directory in which such a command runs. find counts as a reader when it has no option that writes. The CLI,
        // as CliCalls recognizes it, writes below the folder by design, as code-slop review-record does
        private fun operandsExempt(
            command: ShellLine.Command,
            findWrites: Boolean
        ): Boolean =
            when (command.name) {
                FIND -> !findWrites
                GIT -> true
                else -> FileReaders.reads(command.name, command.arguments) || CliCalls.runs(command.name, command.words)
            }

        private const val NULL_DEVICE = "/dev/null"
        private const val FIND = "find"
        private val ROOT = Path.of("/")
        private val FIND_RUNS = setOf("-exec", "-execdir", "-ok", "-okdir")
        private val GIT_DIRECTORIES = setOf("--git-dir", "--git-common-dir", "--absolute-git-dir", "--git-path")
        private val FIND_WRITES =
            setOf("-delete", "-exec", "-execdir", "-ok", "-okdir", "-fprint", "-fprint0", "-fprintf", "-fls")

        // ADR-016 the checks skip the operands of git and the values of its options. They name revisions, pathspecs,
        // and files that git reads or writes, as in git log -- .git/code-slop, git --git-dir=.git log, and
        // git diff --output=x. GitWrites checks the guarded keys of git config
        private const val GIT = "git"
    }
}

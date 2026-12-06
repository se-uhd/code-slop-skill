package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.util.Git
import java.nio.file.Files
import java.nio.file.Path

/**
 * The guard of a push before a shell command, in a repository that requires review records (ADR 016). It lets a push
 * run only in the form `git [-C <dir>] push <options> [<remote> <refspec>...]` and while Git runs the vendored hook
 * `pre-push` ([PushHooks]), which checks the records. It refuses a form that keeps Git from running the hook, and it
 * gives every other form of a push to the user. A push from a clone outside the project goes to [OutsidePush]. The
 * launcher makes the refusals that need no JVM. [configOf] gives the configuration of the turn in a worktree, [project]
 * holds the worktrees of the repository, and [root] is the worktree of the turn.
 */
class PushGuard(
    private val project: Worktrees,
    private val root: Path,
    private val configOf: (Path) -> Config
) {
    private data class Push(
        val git: GitCommand,
        val environment: List<String>,
        val directory: Path?,
        val form: String?,
        val index: Int
    )

    /** The decision on the shell command of [event], or null when it pushes nothing or pushes in the allowed form. */
    fun decide(event: HookEvent): TextGuard.Decision? {
        val command = event.command.orEmpty()
        val line = ShellCommands.of(command) { Posts.read(event.cwd, it) }
        val pushes = pushes(line.commands, event.cwd)
        // ADR-016 a line that may push and that the parser cannot follow goes to the user, such as a script on stdin
        val followed = line.unresolved.isEmpty() || !SHELL_PUSH.containsMatchIn(command)
        return if (pushes.isEmpty() && followed) null else decision(event.client, line, pushes)
    }

    private fun decision(
        client: String,
        line: ShellCommands.Result,
        pushes: List<Push>
    ): TextGuard.Decision? {
        val direct = pushes.filter { it.form == null }
        val refusals = direct.flatMap { refusals(it, environment(line.commands.take(it.index))) }.distinct()
        val alone = line.commands.count { it.name !in INERT || it.writes } == 1
        val outside = pushes.mapNotNull { outside(it, alone) }
        val unresolved = line.unresolved.map { "the guard cannot follow the line: $it" }
        val questions =
            buildList {
                pushes.flatMapTo(this, ::questions)
                outside.flatMapTo(this) { it.questions }
                addAll(unresolved)
            }.distinct()
        val uncovered = outside.flatMap { it.refusals }
        val notes = outside.flatMap { it.notes }
        return when {
            refusals.isNotEmpty() -> TextGuard.Decision.Deny(refusal(refusals))
            uncovered.isNotEmpty() -> TextGuard.Decision.Deny(uncovered(uncovered))
            questions.isNotEmpty() -> question(client, questions)
            notes.isNotEmpty() -> TextGuard.Decision.Allow(notes.joinToString("\n"))
            else -> null
        }
    }

    private fun pushes(
        commands: List<ShellLine.Command>,
        cwd: Path
    ): List<Push> {
        val directories = ShellDirectories(cwd)
        return commands.mapIndexedNotNull { index, run ->
            val directory = directories.before(run)
            val git = GitCommand.of(run.words)
            val at = git?.directories?.fold(directory) { dir, path -> dir?.let { Posts.resolve(it, path) } }
            val form = git?.let { form(it, at) }
            form?.let { Push(git, run.environment, at, it.takeUnless { found -> found == PUSH }, index) }
        }
    }

    // ADR-016 the worktree of the project that a push runs in, also from its Git directory, by the common Git directory
    private fun worktree(directory: Path): Path? {
        val common = Git.commonDir(directory)
        val listed = Git.paths(directory, "worktree", "list", "--porcelain", "-z")?.firstOrNull()
        val main = listed?.removePrefix("worktree ")?.let(Path::of)
        val ours = common != null && common == project.commonDir(root)
        return if (ours) project.of(directory) ?: main else null
    }

    private fun outside(
        push: Push,
        alone: Boolean
    ): OutsidePush.Outcome? {
        val directory = push.directory?.takeIf { Files.isDirectory(it) && Git.commonDir(it) != null }
        return directory?.takeIf { worktree(it) == null }?.let { OutsidePush(root).check(it, push.git, alone) }
    }

    private fun form(
        git: GitCommand,
        directory: Path?
    ): String? {
        val subcommand = git.subcommand
        val nested = nested(git)
        return when {
            subcommand == null -> null
            subcommand == PUSH -> PUSH
            subcommand in PLUMBING -> "git $subcommand, which pushes without the hook pre-push"
            nested != null && SHELL_PUSH.containsMatchIn(nested) -> "git $subcommand runs the command $nested"
            directory == null || ShellLine.MARK in subcommand -> null
            else -> alias(directory, subcommand, 0)?.let { "the alias $subcommand of git, which runs $it" }
        }
    }

    private fun alias(
        directory: Path,
        name: String,
        depth: Int
    ): String? {
        val value = Git.run(directory, "config", "--get", "alias.$name")?.trim() ?: return null
        val first =
            value
                .removePrefix("!")
                .trim()
                .split(Regex("""\s+"""))
                .firstOrNull()
                .orEmpty()
        // ADR-016 an alias at the depth limit that names another alias goes to the user, since the guard does not
        // follow the chain to its end
        return when {
            value.startsWith("!") -> value.takeIf { SHELL_PUSH.containsMatchIn(it) }
            first == PUSH || first in PLUMBING -> value
            depth < MAX_ALIASES -> alias(directory, first, depth + 1)
            else -> value.takeIf { Git.run(directory, "config", "--get", "alias.$first") != null }
        }
    }

    private fun refusals(
        push: Push,
        changes: List<String>
    ): List<String> {
        val options = push.git.options
        return listOfNotNull(
            push.environment.takeIf { it.isNotEmpty() }?.let {
                "the command sets the environment of git: ${it.joinToString(" ")}"
            },
            changes.takeIf { it.isNotEmpty() }?.let {
                "the line changes the environment of the shell before the push: ${it.joinToString("; ")}"
            },
            push.git.globals.takeIf { it.isNotEmpty() }?.let {
                "git has the global option ${it.joinToString(" ")}, which can change the configuration or the hooks"
            },
            options.firstOrNull { prefix(it, NO_VERIFY, NO_VERIFY_MIN) }?.let { "$it skips the hook pre-push" },
            options.firstOrNull { prefix(it, MIRROR, MIRROR_MIN) }?.let {
                "$it pushes every ref, also the refs of the review records in refs/code-slop/"
            },
            push.git.refspecs.firstOrNull(::local)?.let {
                "$it names refs/code-slop/, whose refs keep the objects of the review records in this clone"
            },
            push.git.refspecs.firstOrNull(::tracking)?.let {
                "$it writes refs/remotes/, from which the guard reads the rules and the hook of a push"
            }
        )
    }

    private fun questions(push: Push): List<String> {
        // ADR-016 the subcommand of a push never holds the mark of an expansion, since form() takes no such subcommand
        val words =
            buildList {
                addAll(push.git.directories)
                addAll(push.git.globals)
                addAll(push.git.arguments)
            }
        val directory = push.directory
        val repository = directory?.takeIf { Files.isDirectory(it) && Git.commonDir(it) != null }
        val unknown =
            push.git.unknownOptions
                .takeIf { push.form == null }
                .orEmpty()
        return listOfNotNull(
            push.form,
            EXPANDED.takeIf { words.any { ShellLine.MARK in it } },
            UNFOLLOWED.takeIf { directory == null },
            "the directory $directory of the push is no repository yet, such as a clone that the line makes"
                .takeIf { directory != null && repository == null },
            unknown.takeIf { it.isNotEmpty() }?.let { "git push has the options ${it.joinToString()}, which $UNKNOWN" },
            repository?.let { hooks(it, push.git.remote) }
        )
    }

    private fun hooks(
        directory: Path,
        remote: String?
    ): String? {
        val tree = worktree(directory)
        val problem = tree?.let { PushHooks.problem(directory, it, configOf(it), remote) }
        return problem?.let { "Git would not run the hook: $it" }
    }

    private companion object {
        private fun environment(commands: List<ShellLine.Command>): List<String> =
            commands.mapNotNull { run ->
                val args = run.arguments
                when {
                    run.words.isEmpty() -> {
                        run.environment.joinToString(" ")
                    }

                    run.name in EXPORTS -> {
                        run.words.joinToString(" ")
                    }

                    run.name == "set" && args.any { (it.startsWith("-") && 'a' in it) || it == "allexport" } -> {
                        run.words.joinToString(" ")
                    }

                    else -> {
                        null
                    }
                }
            }

        private fun refusal(reasons: List<String>): String =
            "code-slop refused this push, because ${reasons.joinToString("; ")}. Git checks the review records of " +
                "a push in the hook pre-push (ADR 016), so the guard lets a push run only as git [-C <dir>] push " +
                "<options> [<remote> <refspec>...], without --no-verify, --mirror, refs/code-slop/, another global " +
                "option, and a change of the environment. Push in this form."

        private fun uncovered(reasons: List<String>): String =
            "code-slop refused this push, because the review records of the project do not cover it (ADR 016). Git " +
                "runs no hook of the project in a clone outside the project, so the guard checked the push before " +
                "the call:\n" + reasons.joinToString("\n") { "- $it" } +
                "\nRun the review in the project, or push from the project."

        private fun reasons(reasons: List<String>): String =
            "code-slop cannot tell whether Git checks this push with the hook pre-push, which checks the review " +
                "records of the push (ADR 016), because ${reasons.joinToString("; ")}. "

        private fun question(
            client: String,
            reasons: List<String>
        ): TextGuard.Decision =
            if (client == CODEX) {
                TextGuard.Decision.Deny(reasons(reasons) + CODEX_TERMINAL)
            } else {
                TextGuard.Decision.Ask(reasons(reasons) + asked(client))
            }

        private fun asked(client: String): String =
            if (client == PI) {
                "pi asks the user whether the push may run."
            } else {
                "Claude Code asks the user whether the push may run. Where nobody can answer, as in claude -p, it " +
                    "refuses the push. Push as git [-C <dir>] push <options> [<remote> <refspec>...] instead."
            }

        private fun nested(git: GitCommand): String? {
            val args = git.arguments
            val exec = args.indexOfFirst { it == "-x" || it == "--exec" }
            return when (git.subcommand) {
                "rebase" -> {
                    if (exec >= 0) {
                        args.getOrNull(exec + 1)
                    } else {
                        args.firstOrNull { it.startsWith("--exec=") }?.substringAfter('=')
                    }
                }

                "bisect" -> {
                    args.drop(1).joinToString(" ").takeIf { args.firstOrNull() == "run" }
                }

                "submodule" -> {
                    args
                        .dropWhile { it != "foreach" }
                        .drop(1)
                        .joinToString(" ")
                        .takeIf { "foreach" in args }
                }

                else -> {
                    null
                }
            }
        }

        private fun tracking(refspec: String): Boolean {
            val target = refspec.removePrefix("+").substringAfter(':', refspec.removePrefix("+"))
            return target.removePrefix("refs/").startsWith("remotes/")
        }

        const val PUSH = "push"
        const val CODEX = "codex"
        const val PI = "pi"
        const val NO_VERIFY = "--no-verify"
        const val NO_VERIFY_MIN = 6
        const val MIRROR = "--mirror"
        const val MIRROR_MIN = 3
        const val MAX_ALIASES = 8
        private val PLUMBING = setOf("send-pack", "http-push")
        private val INERT =
            setOf("cd", "pushd", "popd", "echo", "printf", "true", ":", "tail", "head", "cat", "grep", "egrep", "rg") +
                setOf("wc", "sort", "uniq", "tr", "cut", "column", "less", "more")
        private val EXPORTS = setOf("export", "declare", "typeset", "local", "readonly", "unset", "source", ".")
        const val REVIEW_REF = "refs/code-slop/reviews/x"
        const val EXPANDED = "a word of the push comes from an expansion"
        const val UNFOLLOWED =
            "the directory of the push comes from an expansion or a change that the guard does not follow"
        const val UNKNOWN = "the guard does not know"
        private val SHELL_PUSH = Regex("""(?<![\w.-])(git-)?(push|send-pack|http-push)(?![\w.-])""")
        const val CODEX_TERMINAL =
            "Codex cannot ask the user, so code-slop refused it. Push as git [-C <dir>] push <options> [<remote> " +
                "<refspec>...], or ask the user to run the command in a terminal."

        fun prefix(
            option: String,
            full: String,
            minimum: Int
        ): Boolean {
            val name = option.substringBefore('=')
            return name.length >= minimum && full.startsWith(name)
        }

        fun local(refspec: String): Boolean =
            refspec.removePrefix("+").split(':').any { side ->
                val name = side.removePrefix("refs/")
                val glob = Regex(Regex.escape(side).replace("*", "\\E.*\\Q"))
                name.startsWith("code-slop/") || ('*' in side && glob.matches(REVIEW_REF))
            }
    }
}

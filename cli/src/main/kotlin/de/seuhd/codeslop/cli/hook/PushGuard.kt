package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.GitHooksPath
import de.seuhd.codeslop.cli.hook.ShellCommands.Companion.GIT_PUSH
import de.seuhd.codeslop.cli.util.Git
import java.nio.file.Files
import java.nio.file.Path

/**
 * Decides on the pushes in a line that [ShellGuard] has parsed (ADR 016). A push may run only as
 * `git [-C <dir>] push <options> [<remote> <refspec>...]` and only while Git runs the vendored `pre-push` hook
 * ([PushHooks]), which checks the review records. Refuses a form that keeps Git from running the hook, and asks the
 * user about any other form and about a push from a clone outside the project to a project remote ([OutsidePush]).
 * [configOf] gives the configuration of the turn in a worktree, [project] holds the worktrees, [root] is the worktree
 * of the turn, and [home] is the directory of `~`.
 */
class PushGuard(
    private val project: Worktrees,
    private val root: Path,
    private val configOf: (Path) -> Config,
    private val home: String = Posts.home()
) {
    private data class Push(
        val git: GitCommand,
        val environment: List<String>,
        val directory: Path?,
        val form: String?,
        val index: Int
    )

    // ADR-016 a reason to ask about a push. form is true for a reason about the form of the push or of the line, and
    // hooks is the hooks folder that git config core.hooksPath turns on, when Git looks for the hooks elsewhere
    private data class Question(
        val text: String,
        val form: Boolean = true,
        val hooks: String? = null
    )

    // ADR-016 the decision on the pushes of the line, whose commands run in the directories of places, or null when the
    // line pushes nothing or pushes only in the allowed form
    internal fun decision(
        command: String,
        line: ShellCommands.Result,
        places: List<Path?>
    ): TextGuard.Decision? {
        val pushes = pushes(line.commands, places)
        // ADR-016 a line that holds a git push and that the parser cannot follow, such as a script on stdin, goes to
        // the user. ShellGuard asks about a part that the parser skipped, such as the string of env -S
        val followed = line.unfollowed.isEmpty() || !GIT_PUSH.containsMatchIn(command)
        return if (pushes.isEmpty() && followed) null else decision(line, pushes)
    }

    private fun decision(
        line: ShellCommands.Result,
        pushes: List<Push>
    ): TextGuard.Decision? {
        val direct = pushes.filter { it.form == null }
        val refusals = direct.flatMap { refusals(it, environment(line.commands.take(it.index))) }.distinct()
        val unfollowed = line.unfollowed.map { Question("the guard cannot follow the line: $it") }
        val questions =
            buildList {
                pushes.flatMapTo(this, ::questions)
                pushes.mapNotNullTo(this, ::outside)
                addAll(unfollowed)
            }.distinct()
        return when {
            refusals.isNotEmpty() -> TextGuard.Decision.Deny(refusal(refusals))
            questions.isNotEmpty() -> TextGuard.Decision.Ask(reasons(questions))
            else -> null
        }
    }

    private fun pushes(
        commands: List<ShellLine.Command>,
        places: List<Path?>
    ): List<Push> =
        commands.mapIndexedNotNull { index, run ->
            val directory = places[index]
            val git = GitCommand.of(run.words)
            val workDir = git?.directories?.fold(directory) { dir, path -> dir?.let { Posts.resolve(it, path, home) } }
            val form = git?.let { form(it, workDir) }
            form?.let { Push(git, run.environment, workDir, it.takeUnless { found -> found == PUSH }, index) }
        }

    // ADR-016 the project worktree that a push runs in, also from its Git directory, found by the common Git directory
    private fun worktree(directory: Path): Path? {
        val common = Git.commonDir(directory)
        val listed = Git.paths(directory, "worktree", "list", "--porcelain", "-z")?.firstOrNull()
        val main = listed?.removePrefix("worktree ")?.let(Path::of)
        val inProject = common != null && common == project.commonDir(root)
        return if (inProject) project.of(directory) ?: main else null
    }

    // ADR-016 a reason about a push from a clone outside the project is not about the form of the push
    private fun outside(push: Push): Question? {
        val directory = push.directory?.takeIf { Files.isDirectory(it) && Git.commonDir(it) != null }
        val reason = directory?.takeIf { worktree(it) == null }?.let { OutsidePush(root).check(it, push.git) }
        return reason?.let { Question(it, form = false) }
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
            subcommand in PLUMBING -> "git $subcommand, which pushes without the pre-push hook"
            nested != null && GIT_PUSH.containsMatchIn(nested) -> "git $subcommand runs the command $nested"
            directory == null || ShellLine.MARK in subcommand -> null
            else -> alias(directory, subcommand, 0)?.let { "the git alias $subcommand, which runs $it" }
        }
    }

    private val aliases = mutableMapOf<Path, Map<String, String>>()

    // ADR-016 the aliases of the configuration in directory, read once with one git process
    private fun aliasValue(
        directory: Path,
        name: String
    ): String? =
        aliases
            .getOrPut(directory) {
                Git
                    .run(directory, "config", "-z", "--get-regexp", "^alias\\.")
                    ?.split('\u0000')
                    ?.filter { it.isNotEmpty() }
                    ?.associate { it.substringBefore('\n').removePrefix("alias.") to it.substringAfter('\n', "") }
                    .orEmpty()
            }[name.lowercase()]

    private fun alias(
        directory: Path,
        name: String,
        depth: Int
    ): String? {
        val value = aliasValue(directory, name)?.trim() ?: return null
        val first =
            value
                .removePrefix("!")
                .trim()
                .split(Regex("""\s+"""))
                .firstOrNull()
                .orEmpty()
        // ADR-016 an alias at the depth limit that expands to another alias goes to the user, since the guard does not
        // follow the chain to its end
        return when {
            value.startsWith("!") -> value.takeIf { GIT_PUSH.containsMatchIn(it) }
            first == PUSH || first in PLUMBING -> value
            depth < MAX_ALIASES -> alias(directory, first, depth + 1)
            else -> value.takeIf { aliasValue(directory, first) != null }
        }
    }

    private fun refusals(
        push: Push,
        changes: List<String>
    ): List<String> {
        val options = push.git.options
        return listOfNotNull(
            push.environment.takeIf { it.isNotEmpty() }?.let {
                "the command sets environment variables for git: ${it.joinToString(" ")}"
            },
            changes.takeIf { it.isNotEmpty() }?.let {
                "the line changes the shell environment before the push: ${it.joinToString("; ")}"
            },
            push.git.globals.takeIf { it.isNotEmpty() }?.let {
                "git has the global option ${it.joinToString(" ")}, which can change the configuration or the hooks"
            },
            options.firstOrNull { prefix(it, NO_VERIFY, NO_VERIFY_MIN) }?.let { "$it skips the pre-push hook" },
            options.firstOrNull { prefix(it, MIRROR, MIRROR_MIN) }?.let {
                "$it pushes every ref, including the refs of the review records in refs/code-slop/"
            },
            push.git.refspecs.firstOrNull(::local)?.let {
                "$it names refs/code-slop/, which holds the refs that keep the review records in this clone"
            }
        )
    }

    private fun questions(push: Push): List<Question> {
        // ADR-016 the subcommand of a push never has an expansion mark, since form() returns null for such a subcommand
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
        val options =
            unknown.takeIf { it.isNotEmpty() }?.let { "git push has the options ${it.joinToString()}, which $UNKNOWN" }
        val forms =
            listOfNotNull(
                push.form,
                EXPANDED.takeIf { words.any { ShellLine.MARK in it } },
                UNFOLLOWED.takeIf { directory == null },
                "the push runs in $directory, which is not a repository yet, such as a clone that the line creates"
                    .takeIf { directory != null && repository == null },
                options
            )
        return forms.map(::Question) + listOfNotNull(repository?.let { hooks(it, push.git.remote) })
    }

    // ADR-016 a reason about the hooks is not about the form of the push. Where Git looks for the hooks elsewhere,
    // git config core.hooksPath with the hooks folder turns them on, and the guard lets that command run
    private fun hooks(
        directory: Path,
        remote: String?
    ): Question? {
        val tree = worktree(directory) ?: return null
        val config = configOf(tree)
        return PushHooks.problem(directory, tree, config, remote)?.let { problem ->
            val path = GitHooksPath.of(config).trimEnd('/')
            val elsewhere = path.isNotEmpty() && GitHooks.folder(tree, path, directory) == null
            Question("Git would not run the hook: $problem", form = false, hooks = path.takeIf { elsewhere })
        }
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
            "code-slop refused this push, because ${reasons.joinToString("; ")}. The pre-push hook checks the " +
                "review records of a push (ADR 016). The guard therefore lets a push run only as git [-C <dir>] push " +
                "<options> [<remote> <refspec>...], without --no-verify, --mirror, refs/code-slop/, another global " +
                "option, or a change to the environment. Push in this form."

        // ADR-016 the text of a question holds the allowed form of a push only for a reason about the form, and the
        // command that turns the hooks on for a hooks path elsewhere
        private fun reasons(questions: List<Question>): String {
            val reasons = questions.joinToString("; ") { it.text }
            val enable = questions.mapNotNull { it.hooks }.distinct().map { "Enable the hooks with $ENABLE $it." }
            val form = PUSH_FORM.takeIf { questions.any { it.form } }
            val head =
                "code-slop cannot tell whether the pre-push hook, which checks the review records (ADR 016), runs " +
                    "for this push, because $reasons."
            return buildList {
                add(head)
                addAll(enable)
                if (form != null) add(form)
            }.joinToString(" ")
        }

        private fun nested(git: GitCommand): String? =
            GitWrites.nested(git.subcommand, git.arguments)?.takeIf { it.isNotEmpty() }

        const val PUSH = "push"
        const val NO_VERIFY = "--no-verify"
        const val NO_VERIFY_MIN = 6
        const val MIRROR = "--mirror"
        const val MIRROR_MIN = 3
        const val MAX_ALIASES = 8
        private val PLUMBING = setOf("send-pack", "http-push")

        // ADR-016 the commands that change the environment that a later push reads: the declarations, unset, which
        // removes a variable, and source and ., which can set any variable from a file
        private val EXPORTS = ShellCommands.DECLARATIONS + setOf("unset", "source", ".")
        const val REVIEW_REF = "refs/code-slop/reviews/x"
        const val EXPANDED = "a word of the push comes from an expansion"
        const val UNFOLLOWED =
            "the push runs in a directory from an expansion or a directory change that the guard does not follow"
        const val UNKNOWN = "the guard cannot interpret"
        const val PUSH_FORM = "Push as git [-C <dir>] push <options> [<remote> <refspec>...] instead."
        const val ENABLE = "git config core.hooksPath"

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

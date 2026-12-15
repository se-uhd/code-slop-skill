package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.util.Git
import java.nio.file.Path

// ADR-016 checks a git command for ShellGuard. Refuses a write of an alias, core.hooksPath, or an include through git
// config, and asks about a subcommand from an expansion, in the project repository and in a repository that the guard
// cannot determine. hooks is the Git hooks folder, the one value that git config core.hooksPath may set, project is
// the common Git directory of the project, and home is the directory of ~
internal class GitWrites(
    private val hooks: String,
    private val project: Path,
    private val home: String
) {
    /** Checks [command], which runs in [directory] (null when unknown), and adds its answers to [found]. */
    fun check(
        command: ShellLine.Command,
        directory: Path?,
        found: Answers
    ) {
        val git = GitCommand.of(command.words) ?: return
        val expanded = git.subcommand?.contains(ShellLine.MARK) == true
        val refusal = if (git.subcommand == "config") config(git.arguments) else null
        if ((expanded || refusal != null) && applies(git, directory)) {
            if (expanded) found.ask("the git subcommand comes from an expansion")
            refusal?.let(found::refuse)
        }
    }

    // ADR-016 the repository of a git command is that of the directory in which it runs after each -C. It is unknown
    // when that directory is unknown or holds no repository
    private fun applies(
        git: GitCommand,
        directory: Path?
    ): Boolean {
        val workDir = git.directories.fold(directory) { dir, path -> dir?.let { Posts.resolve(it, path, home) } }
        val common = workDir?.let(Git::commonDir)
        return common == null || common == project
    }

    private fun config(args: List<String>): String? {
        val names = names(args)
        if (args.any { it in SECTIONS }) return sections(names)
        val write = args.any { it in WRITES }
        val first = names.getOrNull(0)?.lowercase().orEmpty()
        val second = names.getOrNull(1)?.lowercase().orEmpty()
        val reads = args.any { it in READ_OPTIONS || it in READS }
        return when {
            !write && (names.size < 2 || reads) -> null
            enabling(names) || (!GuardedConfig.guarded(first) && !(write && GuardedConfig.guarded(second))) -> null
            else -> Answers.CONFIG
        }
    }

    // ADR-016 renaming or removing a section of a guarded key changes what git reads
    private fun sections(names: List<String>): String? =
        Answers.CONFIG.takeIf { names.any { GuardedConfig.section(it.lowercase()) } }

    // ADR-016 git config core.hooksPath with the Git hooks folder, which mise install runs
    private fun enabling(names: List<String>): Boolean =
        names.size == 2 && names[0].lowercase() == GuardedConfig.hooksPath && plain(names[1]) == plain(hooks)

    internal companion object {
        // ADR-016 the key and value operands of git config, without its options and their values
        private fun names(args: List<String>): List<String> {
            val names = mutableListOf<String>()
            var index = 0
            while (index < args.size) {
                val word = args[index]
                if (word in CONFIG_VALUED) index++
                if (!word.startsWith("-") && word !in READS && word !in WRITES) names += word
                index++
            }
            return names
        }

        private fun plain(path: String): String = path.removePrefix("./").trimEnd('/')

        // ADR-016 the command that git subcommand runs with args, an empty text when the words do not show it, or null
        // when it runs none. PushGuard checks the command for a push
        internal fun nested(
            subcommand: String?,
            args: List<String>
        ): String? {
            val after = { word: String -> args.dropWhile { it != word }.drop(1).takeIf { word in args } }
            return when (subcommand) {
                "rebase" -> exec(args, "--exec")
                "difftool" -> exec(args, "--extcmd")
                "grep" -> "".takeIf { args.any { GREP_PAGER.matches(it) || prefix(it, "--open-files-in-pager") } }
                "send-email", "filter-branch" -> ""
                "bisect" -> after("run")?.joinToString(" ")
                "submodule" -> after("foreach")?.joinToString(" ")
                else -> null
            }
        }

        // ADR-016 the command of -x, -x<command>, or a prefix of the long option of rebase and difftool that runs a
        // command, as in --exec=<command> and --exe <command>
        private fun exec(
            args: List<String>,
            long: String
        ): String? {
            val index = args.indexOfFirst { it == "-x" || SHORT_EXEC.matches(it) || prefix(it, long) }
            val word = args.getOrNull(index) ?: return null
            return when {
                SHORT_EXEC.matches(word) -> word.drop(2)
                '=' in word && word.startsWith("--") -> word.substringAfter('=')
                else -> args.getOrNull(index + 1).orEmpty()
            }
        }

        // ADR-016 a long option as parse-options reads it: any abbreviation of at least one letter after --
        private fun prefix(
            word: String,
            option: String
        ): Boolean {
            val name = word.substringBefore('=')
            return name.startsWith("--") && name.length >= MIN_PREFIX && option.startsWith(name)
        }

        private const val MIN_PREFIX = 3
        private val GREP_PAGER = Regex("""-[a-zA-Z]*O.*""")
        private val READS = setOf("get", "list")
        private val READ_OPTIONS =
            setOf("--get", "--get-all", "--get-regexp", "--get-urlmatch", "--get-color", "--get-colorbool", "-l") +
                setOf("--list")
        private val SECTIONS = setOf("rename-section", "remove-section", "--rename-section", "--remove-section")
        private val WRITES =
            setOf("set", "unset", "edit", "rename-section", "remove-section", "-e", "--edit", "--add") +
                setOf("--replace-all", "--unset", "--unset-all", "--rename-section", "--remove-section")
        private val CONFIG_VALUED = setOf("-f", "--file", "--blob", "--type", "--default", "--comment", "--value")
        private val SHORT_EXEC = Regex("""-x.+""")
    }
}

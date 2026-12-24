package de.seuhd.codeslop.cli.hook

import java.nio.file.Files
import java.nio.file.Path

/**
 * The push guard of ADR 015 in a repository that requires review records. It refuses `git push --no-verify`, a
 * change of `core.hooksPath`, and a write into `<git-common-dir>/code-slop/`, by the words of a shell command
 * ([CommandText]) or by the path of an edit, which refuses each edit of a Git configuration file. [common] is the
 * common Git directory of the worktree [root], and [hooks] gives the folder of `[hook] git-hooks-path`.
 */
class ShellGuard(
    private val root: Path,
    private val common: Path,
    hooks: () -> String
) {
    private val hooks by lazy(hooks)
    private val folder by lazy { real(common.resolve(Session.FOLDER)) }
    private val commonPaths by lazy { listOf(common.toAbsolutePath().normalize(), real(common)).map(Path::toString) }

    /**
     * The refusals of the shell command [command], empty when the command may run. The guard reads the command twice,
     * once with quotes across lines and once with each quote closed at the end of its line, and refuses what either
     * reading refuses.
     */
    fun command(command: String): List<Refusal> =
        listOf(false, true)
            .flatMap { lines -> refusals(CommandText.parts(command, lines)) }
            .distinctBy { it.kind to it.part }

    /** The refusals of an edit of the file [path], empty when the edit may run. */
    fun edit(path: Path): List<Refusal> {
        val real = real(path)
        return listOfNotNull(
            when {
                real.startsWith(folder) -> Refusal.folderEdit(path.toString(), folder.toString())
                configFile(real) -> Refusal.configEdit(path.toString())
                else -> null
            }
        )
    }

    private fun refusals(parts: List<CommandText.Part>): List<Refusal> =
        parts.flatMap { part -> listOfNotNull(noVerify(part), hooksPath(part)) } + listOfNotNull(folderWrite(parts))

    // ADR-015 a word push after a word git, or the program git-push, and after it a prefix of --no-verify from --no-v
    // on. Git takes --no-veri and longer as a unique prefix and refuses the shorter ones as ambiguous
    private fun noVerify(part: CommandText.Part): Refusal? {
        val words = part.words.map(::bare)
        val names = words.map { it.substringAfterLast('/') }
        val git = names.indexOf(GIT)
        val push =
            names.indices.firstOrNull { index ->
                names[index] == "git-push" || (words[index] == PUSH && git in 0 until index)
            } ?: return null
        val option = words.drop(push + 1).firstOrNull { it.length >= SHORTEST && NO_VERIFY.startsWith(it) }
        return option?.let { Refusal.noVerify(part.text, it) }
    }

    // ADR-015 in a part with the word git, a word that sets core.hooksPath with =, as -c and --config-env do, the
    // key after -c or --config-env, and the key after the word config, unless git config reads it or sets the hooks
    // folder
    private fun hooksPath(part: CommandText.Part): Refusal? {
        val words = part.words.map(::bare)
        if (words.none { it.substringAfterLast('/') == GIT }) return null
        val config = words.indexOf("config")
        val changed by lazy { changes(words.drop(config + 1)) }
        return words.indices.firstNotNullOfOrNull { index ->
            val word = words[index].lowercase()
            when {
                KEY !in word -> {
                    null
                }

                '=' in word || words.getOrNull(index - 1) in SETTERS -> {
                    Refusal.hooksPathWord(part.text, words[index], plain(hooks))
                }

                word == KEY && config in 0 until index && changed -> {
                    Refusal.gitConfig(part.text, plain(hooks))
                }

                else -> {
                    null
                }
            }
        }
    }

    // ADR-015 whether git config changes core.hooksPath to another value than the hooks folder, or removes it
    private fun changes(arguments: List<String>): Boolean {
        val key = arguments.indexOfFirst { it.equals(KEY, ignoreCase = true) }
        val before = arguments.take(key)
        val after = arguments.drop(key + 1)
        val reads = before.any { it in READS } || (after.isEmpty() && before.none { it in CHANGES })
        val values = after.filterNot { it.startsWith("-") }
        val sets = values.size == 1 && allowed(values.single()) && before.none { it in UNSETS }
        return !reads && !sets
    }

    // ADR-015 the hooks folder relative to the worktree, with or without ./ and a trailing /, or as its absolute path
    private fun allowed(value: String): Boolean {
        val wanted = plain(hooks)
        if (wanted.isEmpty()) return false
        val path = runCatching { Path.of(value) }.getOrNull()
        return plain(value) == wanted || (path != null && path.isAbsolute && real(path) == real(root.resolve(wanted)))
    }

    // ADR-015 a command with a word that holds the name code-slop, a form of the Git directory, and a write: a command
    // of WRITERS, sed -i, find -delete, or an output redirection into a target with the name. The refused part is the
    // first part that writes
    private fun folderWrite(parts: List<CommandText.Part>): Refusal? {
        val words = parts.flatMap { it.words + it.targets }
        val name = words.firstOrNull { NAME.containsMatchIn(it) }
        return if (name == null || words.none { word -> directory(word) }) {
            null
        } else {
            parts.firstOrNull(::writes)?.let { Refusal.folderCommand(it.text, name, folder.toString()) }
        }
    }

    private fun directory(word: String): Boolean = GIT_DIRECTORY.containsMatchIn(word) || commonPaths.any { it in word }

    private fun writes(part: CommandText.Part): Boolean {
        val words = part.words.map(::bare)
        val names = words.map { it.substringAfterLast('/') }
        val sed = "sed" in names && words.any { it.startsWith("-i") || it.startsWith("--in-place") }
        return names.any { it in WRITERS } || "-delete" in words || sed || part.targets.any(NAME::containsMatchIn)
    }

    private fun configFile(path: Path): Boolean {
        val real = real(common)
        val worktree = path.parent?.parent == real.resolve("worktrees") && path.fileName.toString() == WORKTREE_CONFIG
        return path == real.resolve("config") || path == real.resolve(WORKTREE_CONFIG) || worktree
    }

    companion object {
        // ADR-015 the real path of a path that may not exist yet, through the real path of its nearest existing parent
        private fun real(path: Path): Path {
            val normal = path.toAbsolutePath().normalize()
            var base = normal
            while (!Files.exists(base) && base.parent != null) base = base.parent
            return runCatching { base.toRealPath().resolve(base.relativize(normal)).normalize() }.getOrDefault(normal)
        }

        private fun plain(path: String): String = path.removePrefix("./").trimEnd('/')

        // ADR-015 a word without a variable assignment whose value is a command substitution, and without the
        // parentheses, braces, backticks, and $ around it, so that $(git, out=$(git, and --no-verify) read as git and
        // --no-verify
        private fun bare(word: String): String {
            val value = ASSIGNED.find(word)?.takeIf { it.range.first == 0 }?.let { word.substring(it.range.last + 1) }
            return (value ?: word).trim('(', ')', '{', '}', '`', '$')
        }

        private val ASSIGNED = Regex("""[A-Za-z_][A-Za-z0-9_]*(\[[^]]*])?\+?=(?=\$\(|`)""")

        private const val GIT = "git"
        private const val PUSH = "push"
        private const val KEY = "core.hookspath"
        private const val NO_VERIFY = "--no-verify"
        private const val WORKTREE_CONFIG = "config.worktree"
        private const val SHORTEST = "--no-v".length
        private val SETTERS = setOf("-c", "--config-env")
        private val READS = setOf("--get", "--get-all", "--get-regexp", "--get-urlmatch", "get", "-l", "--list", "list")
        private val UNSETS = setOf("--unset", "--unset-all", "unset")
        private val CHANGES = UNSETS + setOf("--replace-all", "--add", "-e", "--edit", "edit")
        private val WRITERS =
            setOf(
                "rm",
                "rmdir",
                "unlink",
                "mv",
                "cp",
                "ln",
                "touch",
                "mkdir",
                "tee",
                "truncate",
                "dd",
                "rsync",
                "chmod"
            )

        // ADR-015 the name of the folder, which no letter, digit, _, ., or - follows, so that code-slop-skill and
        // code-slop.toml do not name it
        private val NAME = Regex(Regex.escape(Session.FOLDER) + """(?![\w.-])""")

        // ADR-015 .git as a name of its own, and the options of git rev-parse that print the Git directory or a path
        // in it
        private val GIT_DIRECTORY =
            Regex("""(?<![\w.-])\.git(?![\w.-])|--git-dir|--git-common-dir|--absolute-git-dir|--git-path""")
    }
}

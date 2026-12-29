package de.seuhd.codeslop.cli.util

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

/**
 * Runs Git in a directory. Every method returns null when Git fails, such as outside a repository. A Git call runs
 * until it ends, and the hook timeout of an agentic coding tool ends a command that waits too long.
 */
object Git {
    // External: https://git-scm.com/docs/git-check-ignore#_output with --verbose and -z, a match has four fields: the
    // source, the line number, the pattern, and the path
    private const val IGNORE_FIELDS = 4
    private const val PATH = 3
    private const val GLOB = "*?[\\"

    // External: https://git-scm.com/docs/git#_environment_variables a path reads as itself, not as a glob or with
    // magic, and Git refuses the other global pathspec settings of the caller together with the literal one
    private val LITERAL =
        mapOf(
            "GIT_LITERAL_PATHSPECS" to "1",
            "GIT_GLOB_PATHSPECS" to "0",
            "GIT_NOGLOB_PATHSPECS" to "0",
            "GIT_ICASE_PATHSPECS" to "0"
        )

    // External: https://git-scm.com/docs/git-check-ignore the command refuses every global pathspec setting, and it
    // reads a path without glob once it skips the index, so a path needs only ./ before a leading colon
    private val PLAIN = LITERAL.mapValues { "0" }

    /** Runs `git -C dir args` and returns its standard output without the final newline, or null when it fails. */
    fun run(
        dir: Path,
        vararg args: String
    ): String? = exec(dir, args.toList())?.takeIf { it.code == 0 }?.text

    /** The exit code, the output [bytes], and the messages ([error]) of a Git run, and the output as [text]. */
    class Output(
        val code: Int,
        val bytes: ByteArray,
        val error: String = ""
    ) {
        /** The whole output as text, such as the content of a file, which can end with `\r\n`. */
        val content: String get() = String(bytes)

        /** The output without the final line feeds. */
        val text: String get() = String(bytes).trimEnd('\n')

        /** The paths in the output of a call with `-z`, as [Git.paths] gives them. */
        val paths: List<String> get() = text.split('\u0000').filter { it.isNotEmpty() }
    }

    /**
     * Runs `git -C dir args` with [input] and the variables [env], and returns its exit code and output, or null when
     * Git cannot start. Git writes into a temporary file, so it never waits for a reader. Each path is literal, except
     * in a call that can run a hook of the repository ([hooks]), which then gets the variables of the caller.
     */
    fun exec(
        dir: Path,
        args: List<String>,
        input: ByteArray? = null,
        env: Map<String, String> = emptyMap(),
        hooks: Boolean = false
    ): Output? {
        if (!Files.isDirectory(dir)) return null
        val output = Files.createTempFile("code-slop-git", ".out")
        val errors = Files.createTempFile("code-slop-git", ".err")
        return try {
            val process =
                runCatching {
                    ProcessBuilder(listOf("git", "-C", dir.toString()) + args)
                        .redirectError(errors.toFile())
                        .redirectOutput(output.toFile())
                        .also { if (!hooks) it.environment().putAll(LITERAL) }
                        .also { it.environment().putAll(env) }
                        .start()
                }.getOrNull()
            try {
                process?.outputStream?.use { stream -> input?.let { stream.write(it) } }
            } catch (_: IOException) {
            }
            process?.let { Output(it.waitFor(), Files.readAllBytes(output), String(Files.readAllBytes(errors)).trim()) }
        } finally {
            Files.deleteIfExists(output)
            Files.deleteIfExists(errors)
        }
    }

    /** The root of the worktree that holds [dir]. */
    fun toplevel(dir: Path): Path? = run(dir, "rev-parse", "--show-toplevel")?.let { Path.of(it).toRealPath() }

    /**
     * Whether HEAD of the worktree [root] names a branch without a commit, as in a new repository. For a branch with a
     * damaged ref, `rev-parse` fails without a message as well, but `symbolic-ref` fails too.
     */
    fun unborn(root: Path): Boolean =
        run(root, "rev-parse", "-q", "--verify", "HEAD") == null && run(root, "symbolic-ref", "-q", "HEAD") != null

    /** The common Git directory of the repository that holds [dir], the same for all of its worktrees. */
    fun commonDir(dir: Path): Path? =
        run(dir, "rev-parse", "--path-format=absolute", "--git-common-dir")?.let { Path.of(it).toRealPath() }

    /**
     * For each file in [relative], relative to the worktree [root], that Git ignores, the rule that ignores it as
     * `<file>:<line>: <pattern>`, such as `.gitignore:2: .claude/`. Git never ignores a tracked file.
     */
    fun ignoreRules(
        root: Path,
        relative: Collection<String>
    ): Map<String, String> {
        val [globs, plain] = relative.partition { path -> path.any { it in GLOB } }
        val sparse = run(root, "config", "--type=bool", "core.sparseCheckout") == "true"
        val indexed = if (sparse) checkIgnore(root, plain) else null
        val rules = checkIgnore(root, if (indexed == null) relative else globs, listOf("--no-index")).orEmpty()
        val tracked = if (rules.isEmpty()) emptySet() else paths(root, "ls-files", "-z", "--cached").orEmpty().toSet()
        return indexed.orEmpty() + (rules - tracked)
    }

    private fun checkIgnore(
        root: Path,
        relative: Collection<String>,
        options: List<String> = emptyList()
    ): Map<String, String>? {
        if (relative.isEmpty()) return emptyMap()
        val input = relative.joinToString("") { "./$it\u0000" }
        val fields =
            exec(root, listOf("check-ignore", "--stdin", "-z", "-v") + options, input.toByteArray(), PLAIN)
                ?.takeIf { it.code <= 1 }
                ?.text
                ?.split('\u0000')
        return fields
            ?.chunked(IGNORE_FIELDS)
            ?.filter { it.size == IGNORE_FIELDS && !it[2].startsWith("!") }
            ?.associate { fields -> fields[PATH].removePrefix("./") to "${fields[0]}:${fields[1]}: ${fields[2]}" }
    }

    /**
     * The paths that `git -C dir args` prints, where [args] include `-z`. Without `-z`, Git puts a path with a
     * non-ASCII character, a quote, a backslash, or a control character in C quotes, which no caller can match.
     */
    fun paths(
        dir: Path,
        vararg args: String
    ): List<String>? = exec(dir, args.toList())?.takeIf { it.code == 0 }?.paths

    /**
     * The files that the commit [revision] adds or changes against its first parent, or with [filter] `D` deletes, as
     * paths relative to the worktree [root]. For a merge, they are the files that differ from its first parent, and for
     * a root commit, all of its files.
     */
    fun commitFiles(
        root: Path,
        revision: String,
        filter: String = "d"
    ): List<String> {
        val parent = run(root, "rev-parse", "-q", "--verify", "$revision^1^{commit}")
        val trees = if (parent == null) listOf("--root", revision) else listOf(parent, revision)
        val args = listOf("diff-tree", "-z", "--no-commit-id", "--name-only", "-r", "--diff-filter=$filter") + trees
        return paths(root, *args.toTypedArray()).orEmpty()
    }
}

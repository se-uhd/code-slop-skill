package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.util.Git
import de.seuhd.codeslop.cli.util.GitTree
import de.seuhd.codeslop.cli.util.sha256
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path

/**
 * The paths of the files of the worktree [root] that differ from HEAD and of the [untracked] files that Git does not
 * ignore. [existing] holds the files that exist, a link as the path of its target, without the files that Git ignores.
 * [deleted] holds the tracked files that are gone, and [failures] a row for each list of files that Git could not give.
 */
class ChangedPaths(
    private val root: Path,
    worktrees: Worktrees
) {
    private val rows = mutableListOf<String>()
    val failures: List<String> = rows
    val untracked: List<String>
    val existing: List<String>
    val deleted: List<String>
    private val missing: List<String>

    init {
        untracked = listed(UNTRACKED, "untracked files")
        // ADR-017 a branch without a commit gives no HEAD to compare with, so `git diff HEAD` would fail there
        val tracked = if (Git.unborn(root)) emptyList() else listed(TRACKED, "tracked files")
        // ADR-016 the end of a turn leaves out the files that Git ignores, also the target of a link
        val targets = worktrees.relative(root, (tracked + untracked).map(root::resolve))
        existing = targets - Git.ignoreRules(root, targets).keys
        missing = tracked.filterNot { Files.isRegularFile(root.resolve(it)) }
        deleted = missing.filterNot { Files.exists(root.resolve(it), NOFOLLOW_LINKS) }
    }

    /** The files that differ from HEAD, those that exist and those that are gone. */
    val all: List<String> get() = existing + missing

    /**
     * The state of the files for a later [StartState], without a file that cannot be read. It keeps the content of each
     * file that [compared] accepts as an object of Git.
     */
    fun start(compared: (String) -> Boolean): Session.Start {
        val states = existing.mapNotNull { path -> runCatching { path to state(root, path) }.getOrNull() }.toMap()
        val kept = states.keys.filter { '\n' !in it && compared(it) }
        // External: https://git-scm.com/docs/git-hash-object --stdin-paths reads one path per line, without a limit
        val input = kept.joinToString("") { "./$it\n" }.toByteArray()
        val ids = if (kept.isEmpty()) emptyList() else output(STORED, "content of the files", input)?.text?.lines()
        val commit = Git.run(root, "rev-parse", "-q", "--verify", "HEAD").orEmpty()
        return Session.Start(commit, states + missing.associateWith { null }, kept.zip(ids.orEmpty()).toMap())
    }

    private fun listed(
        args: List<String>,
        files: String
    ): List<String> = output(args, files)?.paths.orEmpty()

    // ADR-017 the output of `git args` for the [files], or null and a row in [failures] when the call fails
    private fun output(
        args: List<String>,
        files: String,
        input: ByteArray? = null
    ): Git.Output? {
        val output = Git.exec(root, args, input)
        if (output?.code == 0) return output
        rows += failedCall(root, "The command left out the $files", args, output)
        return null
    }

    private companion object {
        private val UNTRACKED = listOf("ls-files", "-z", "--others", "--exclude-standard")
        private val STORED = listOf("hash-object", "-w", "--no-filters", "--stdin-paths")
        private val TRACKED = listOf("diff", "--name-only", "-z", "--no-renames", "HEAD")
    }
}

/**
 * The state of the worktree [root] at the [start] of a session, or null without one (ADR 016), against the [listed]
 * files, which differ from HEAD now.
 */
class StartState(
    private val root: Path,
    private val start: Session.Start?,
    private val listed: List<String>
) {
    private val files = start?.files.orEmpty()
    private val head by lazy { GitTree(root, "HEAD") }
    private val compared = mutableMapOf<String, Boolean>()

    /**
     * HEAD with each file that differed from it at the start as the file was then, or null when no file did. A file
     * that a commit changed since the start is that of HEAD, unless it is again as it was at the start.
     */
    val tree: GitTree? by lazy {
        val then = GitTree(root, start?.commit.orEmpty())
        val replaced =
            files
                .filterKeys { then.id(it) == head.id(it) || !changed(it) }
                .mapValues { [path, state] -> state?.let { start?.contents?.get(path).orEmpty() } }
        GitTree(root, "HEAD", replaced).takeIf { replaced.isNotEmpty() }
    }

    /** The files that differed from HEAD at the start and that changed after it, also those that equal HEAD now. */
    val touched: List<String> get() = files.keys.filter(::changed)

    /**
     * Whether the file at [path], or a file in the folder at [path], changed after the start. Without a start or a
     * path, the answer is yes.
     */
    fun changed(path: String): Boolean = start == null || path.isEmpty() || compared.getOrPut(path) { differs(path) }

    private fun differs(path: String): Boolean {
        val file = runCatching { "${root.relativize(root.resolve(path).toRealPath())}" }.getOrDefault(path)
        return if (file in files) {
            runCatching { state(root, file) != files[file] }.getOrDefault(true)
        } else {
            file in listed || unlisted(file) || listed.any { it.startsWith("$file/") && changed(it) }
        }
    }

    // ADR-016 the list lacks an ignored file, a staged file without HEAD, and each file after a failed call of Git
    private fun unlisted(file: String): Boolean =
        if (Files.isRegularFile(root.resolve(file))) {
            head.held(listOf(file)).isEmpty()
        } else {
            file in head && Files.notExists(root.resolve(file), NOFOLLOW_LINKS)
        }
}

// ADR-016 the SHA-256 of the file at [path] relative to [root], or null without a regular file
private fun state(
    root: Path,
    path: String
): String? = root.resolve(path).takeIf { Files.isRegularFile(it) }?.let { sha256(it) }

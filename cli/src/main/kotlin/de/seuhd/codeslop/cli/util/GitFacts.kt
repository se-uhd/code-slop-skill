package de.seuhd.codeslop.cli.util

import java.nio.file.Path

/**
 * The facts of Git that one decision of a hook reads, each asked one time: the location of a directory, the
 * configuration, the remotes, the main worktree, and the directory of the hooks. A decision makes its own, so that the
 * next decision sees each change. No decision writes a commit, a ref, or the configuration. The only write is the
 * `git fetch` of a push from a clone outside the project, which adds objects.
 */
class GitFacts {
    /** The root of a worktree and the common Git directory of its repository, each null without one. */
    data class Location(
        val toplevel: Path?,
        val commonDir: Path?
    )

    private val locations = mutableMapOf<Path, Location>()
    private val configs = Facts(GitConfig::read)
    private val remotes = Facts(GitRemotes::read)
    private val pushes = Facts<Pair<Path, String>, List<String>?> { (dir, name) -> GitRemotes.pushUrls(dir, name) }
    private val mains = Facts { dir: Path -> Git.paths(dir, "worktree", "list", "--porcelain", "-z")?.firstOrNull() }
    private val hooks =
        Facts { dir: Path -> Git.run(dir, "rev-parse", "--path-format=absolute", "--git-path", "hooks") }

    /**
     * The root of the worktree that holds [dir] and the common Git directory of its repository, with one Git process.
     * In a Git directory, `rev-parse` prints the common Git directory before it fails on `--show-toplevel`, so the
     * location has a common Git directory only. The root gets the same location, so it needs no Git process.
     */
    fun location(dir: Path): Location =
        locations.getOrPut(dir) {
            val args = listOf("rev-parse", "--path-format=absolute", "--git-common-dir", "--show-toplevel")
            val output = Git.exec(dir, args)
            val lines =
                output
                    ?.text
                    ?.lines()
                    ?.filter { it.isNotEmpty() }
                    .orEmpty()
            val common = lines.firstOrNull()?.let { Path.of(it).toRealPath() }
            val top = lines.getOrNull(1)?.takeIf { output?.code == 0 }?.let { Path.of(it).toRealPath() }
            Location(top, common).also { location -> top?.let { locations.putIfAbsent(it, location) } }
        }

    fun toplevel(dir: Path): Path? = location(dir).toplevel

    fun commonDir(dir: Path): Path? = location(dir).commonDir

    /** The configuration of Git in [dir]. */
    fun config(dir: Path): GitConfig = configs[dir]

    /** The URLs of the remotes of the configuration of the repository of [dir]. */
    fun remotes(dir: Path): GitRemotes = remotes[dir]

    /** The URLs that `git push <name>` in [dir] pushes to, for a remote or a URL [name], or null when Git fails. */
    fun pushUrls(
        dir: Path,
        name: String
    ): List<String>? = pushes[dir to name]

    /** The main worktree of the repository of [dir], the first that `git worktree list` names. */
    fun mainWorktree(dir: Path): Path? = mains[dir]?.removePrefix("worktree ")?.let(Path::of)

    /** The absolute directory in which Git looks for the hooks of a command in [dir]. */
    fun hooksDir(dir: Path): String? = hooks[dir]

    private class Facts<K, V>(
        private val read: (K) -> V
    ) {
        private val values = mutableMapOf<K, V>()

        operator fun get(key: K): V = if (key in values) values.getValue(key) else read(key).also { values[key] = it }
    }
}

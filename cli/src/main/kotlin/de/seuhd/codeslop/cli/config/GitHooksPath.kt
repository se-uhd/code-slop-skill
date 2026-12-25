package de.seuhd.codeslop.cli.config

/**
 * The Git hooks directory of a repository, relative to the root of a worktree, as `[hook] git-hooks-path` sets it.
 * The guard of a push checks that Git runs the hooks in it, and a change in it is never exempt.
 */
object GitHooksPath {
    /** The directory when `[hook] git-hooks-path` is not set. */
    const val DEFAULT = ".githooks"

    /** The directory that [config] sets, or [DEFAULT]. */
    fun of(config: Config): String = config.string("hook.git-hooks-path") ?: DEFAULT

    /**
     * The directory that [config] sets, or [DEFAULT], read without failing for the commands that the hooks call,
     * because the hook commands let a failure pass: a value of another type gives the empty path, which names no
     * folder (ADR 015).
     */
    fun orNone(config: Config): String =
        try {
            of(config)
        } catch (_: ConfigException) {
            ""
        }
}

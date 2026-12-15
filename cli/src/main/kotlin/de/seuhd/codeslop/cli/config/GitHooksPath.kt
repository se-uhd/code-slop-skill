package de.seuhd.codeslop.cli.config

/**
 * The Git hooks directory of a repository, relative to the root of a worktree, as `[hook] git-hooks-path` sets it.
 * `vendor` writes the `pre-push` hook there, and the guard of a push checks that Git runs the hooks in it.
 */
object GitHooksPath {
    /** The directory when `[hook] git-hooks-path` is not set. */
    const val DEFAULT = ".githooks"

    /** The directory that [config] sets, or [DEFAULT]. */
    fun of(config: Config): String = config.string("hook.git-hooks-path") ?: DEFAULT
}

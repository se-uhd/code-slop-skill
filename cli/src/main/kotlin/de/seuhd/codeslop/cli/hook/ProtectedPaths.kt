package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.review.WitnessCheck.Companion.SESSIONS

// ADR-016 the one table of the names of what the guard protects. ConfigFiles, GuardedNames, and ShellGuard build their
// paths and patterns from it
internal object ProtectedPaths {
    /** The name of the Git directory of a worktree. */
    const val GIT_DIRECTORY = ".git"

    /** The code-slop folder in the common Git directory, which holds the review records and the session records. */
    const val FOLDER = Session.FOLDER

    /** The Git configuration file of the common Git directory. */
    const val CONFIG = "config"

    /** The Git configuration file of a worktree, in the common Git directory or in that of a linked worktree. */
    const val WORKTREE_CONFIG = "config.worktree"

    /**
     * Matches a name of what the guard protects in a text, in any case: the Git directory as a part of a path, the
     * code-slop folder, the key hooksPath, and review-record. A session variable matches as a whole name in its case.
     */
    val NAMES =
        Regex(
            "(?i:(?<![\\w.-])" + Regex.escape(GIT_DIRECTORY) + "(?![\\w.-])|" +
                listOf(FOLDER, HOOKS_PATH, REVIEW_RECORD).joinToString("|", transform = Regex::escape) + ")" +
                "|(?<!\\w)${SESSIONS.joinToString("|", "(?:", ")", transform = Regex::escape)}(?!\\w)"
        )

    private const val HOOKS_PATH = "hookspath"
    private const val REVIEW_RECORD = "review-record"
}

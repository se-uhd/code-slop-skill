package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.review.RemoteCommits
import de.seuhd.codeslop.cli.review.ReviewConfig
import java.nio.file.Path

/**
 * The decision whether a configuration requires review records, for the hooks and `review-record` (ADR 016). Beside the
 * configuration of the turn, the configuration of each commit of [deciding] counts: the upstream commit and the default
 * branch of each remote. The decision reads a committed configuration only from the objects in the clone.
 * [ReviewHooks.applies] combines these configurations by the rule of the push guard.
 */
object ReviewRequirement {
    /**
     * Whether [config] requires review records: by [ReviewConfig.requires], or as a configuration that Git cannot read
     * ([Config.UNREADABLE]) or that is not TOML ([Config.INVALID]).
     */
    fun requires(config: Config): Boolean =
        config === Config.UNREADABLE || config === Config.INVALID || ReviewConfig.requires(config)

    /**
     * The configuration file of the commit [revision] of the worktree [root] for the session record, read only from
     * the objects in the clone. Where Git cannot read it, it is [Session.Committed.unreadable].
     */
    fun committedFile(
        root: Path,
        revision: String
    ): Session.Committed {
        val files = Config.committedTexts(root, revision, RemoteCommits.reader(root), count = 1)
        val first = files?.firstOrNull()
        return if (files == null) Session.Committed.UNREADABLE else Session.Committed(first?.first, first?.second)
    }

    /**
     * The configuration of each commit beside the turn that sets whether a push from [root] needs review records, by
     * commit: the upstream commit and the default branch of each remote ([RemoteCommits.defaults]).
     */
    fun deciding(root: Path): Map<String, Config> {
        val upstream = RemoteCommits.local(root, listOf("rev-parse", "-q", "--verify", "@{upstream}^{commit}"))
        val commits = (listOfNotNull(upstream) + RemoteCommits.defaults(root).values).distinct()
        return commits.associateWith { Config.committed(root, it, RemoteCommits.reader(root)) }
    }
}

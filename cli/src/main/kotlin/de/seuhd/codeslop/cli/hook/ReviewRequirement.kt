package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.review.RemoteCommits
import de.seuhd.codeslop.cli.review.ReviewConfig
import java.nio.file.Path

/**
 * The decision whether a push from a worktree needs review records, for the commands and `write-review-record` (ADR
 * 009). Beside the configuration of HEAD, the configuration of each commit of [deciding] counts: the upstream commit
 * and the default branch of each remote. The decision reads a committed configuration only from the objects in the
 * clone, so that neither an uncommitted change, nor a commit of the agent, nor an old branch turns the guard off.
 */
object ReviewRequirement {
    /**
     * Whether [config] requires review records: by [ReviewConfig.requires], or as a configuration that Git cannot read
     * ([Config.UNREADABLE]) or that is not TOML ([Config.INVALID]).
     */
    fun requires(config: Config): Boolean =
        config === Config.UNREADABLE || config === Config.INVALID || ReviewConfig.requires(config)

    /**
     * The configuration of the commit [revision] of the worktree [root], read only from the objects in the clone, and
     * [Config.UNREADABLE] where Git cannot read it without a fetch.
     */
    fun config(
        root: Path,
        revision: String = "HEAD"
    ): Config = Config.committed(root, revision, RemoteCommits.reader(root))

    /** Whether the configuration of HEAD of [root] or of a commit of [deciding] requires review records. */
    fun applies(root: Path): Boolean = requires(config(root)) || deciding(root).values.any(::requires)

    /**
     * The configuration of each commit beside HEAD that sets whether a push from [root] needs review records, by
     * commit: the upstream commit and the default branch of each remote ([RemoteCommits.defaults]).
     */
    fun deciding(root: Path): Map<String, Config> {
        val upstream = RemoteCommits.local(root, listOf("rev-parse", "-q", "--verify", "@{upstream}^{commit}"))
        val commits = (listOfNotNull(upstream) + RemoteCommits.defaults(root).values).distinct()
        return commits.associateWith { Config.committed(root, it, RemoteCommits.reader(root)) }
    }
}

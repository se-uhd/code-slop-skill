package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.util.Git

/**
 * The commits of the remote of a push from which `check-review` reads (ADR 016). The configuration comes from the
 * commit of the ref when it requires a review, and else from the default branch, so that an old ref without the table
 * does not weaken `required`. The pushed commits start after these two commits. A commit that the clone lacks stops
 * the check, and only a remote without refs makes a first push.
 */
class RemoteCommits(
    private val trees: Trees
) {
    private val advertised = mutableMapOf<String, Map<String, String>>()

    /**
     * The commits from which the check of an update reads: the [config] commit, null for the first push, and the
     * [excluded] commits of the ref and the default branch. A [failure] stops the check.
     */
    data class Source(
        val config: String?,
        val excluded: List<String>,
        val failure: String? = null
    )

    /** The commits of the remote [url] from which the check of [update] reads. */
    fun source(
        update: PushCheck.Update,
        url: String
    ): Source {
        val refs = advertised(url)
        val remote = update.remote.takeUnless(::zero)
        val default = DEFAULT_REFS.firstNotNullOfOrNull { refs[it] }
        val known = listOfNotNull(remote, default).distinct()
        val lacking = known.filterNot(trees::exists).joinToString { it.take(SHORT) }
        return when {
            refs.isEmpty() && remote == null -> {
                Source(null, emptyList())
            }

            lacking.isNotEmpty() -> {
                failure(
                    "${update.remoteRef}: the remote has $lacking, which this clone lacks. $FETCH"
                )
            }

            known.isEmpty() -> {
                failure("${update.remoteRef}: $url names no default branch, so [review] is unknown.")
            }

            else -> {
                Source(known.firstOrNull(::required) ?: known.first(), known)
            }
        }
    }

    /** The commits of the refs that [remote] advertises, by the name of the ref. */
    fun advertised(remote: String): Map<String, String> =
        advertised.getOrPut(remote) {
            Git
                .run(trees.root, "ls-remote", remote)
                ?.lines()
                ?.mapNotNull { line -> line.split('\t').takeIf { it.size == 2 }?.let { it[1] to it[0] } }
                ?.filterNot { (ref, _) -> ref.endsWith("^{}") }
                ?.toMap()
                .orEmpty()
        }

    private fun failure(message: String): Source = Source(null, emptyList(), message)

    private fun required(commit: String): Boolean =
        runCatching { ReviewConfig(Config.committed(trees.root, commit)).required }.getOrDefault(true)

    private companion object {
        const val SHORT = 12
        const val FETCH = "Run git fetch, and push again."
        private val DEFAULT_REFS = listOf("HEAD", "refs/heads/main", "refs/heads/master")

        fun zero(commit: String): Boolean = commit.all { it == '0' }
    }
}

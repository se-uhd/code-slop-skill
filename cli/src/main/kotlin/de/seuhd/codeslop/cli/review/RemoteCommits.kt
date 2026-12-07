package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.util.Git

/**
 * The commits of the remote of a push from which `check-review` reads (ADR 016): the commit of the ref and the default
 * branch. Their stricter configuration and pin count, so that an old ref does not weaken the rules, and the pushed
 * commits start after them. A commit that the clone lacks stops the check, and only a remote without refs makes a first
 * push.
 */
class RemoteCommits(
    private val trees: Trees
) {
    private val advertised = mutableMapOf<String, Map<String, String>>()

    /**
     * The commits from which the check of an update reads: the commit of the ref and the default branch, whose
     * configurations count and after which the pushed commits start, or none for the first push. A [failure] stops the
     * check.
     */
    data class Source(
        val commits: List<String>,
        val failure: String? = null
    )

    /** The commits of the remote [url] from which the check of [update] reads. */
    fun source(
        update: PushCheck.Update,
        url: String
    ): Source = source(update, advertised(url), url)

    /**
     * The commits from which the check of [update] reads, for the remote [name] with the refs [refs] by the name of
     * each ref, such as the refs of `refs/remotes/` before a push.
     */
    fun source(
        update: PushCheck.Update,
        refs: Map<String, String>,
        name: String
    ): Source {
        val remote = update.remote.takeUnless(::zero)
        val default = DEFAULT_REFS.firstNotNullOfOrNull { refs[it] }
        val known = listOfNotNull(remote, default).distinct()
        val commits = trees.commits(known)
        val lacking = known.filter { commits[it] == null }.joinToString { it.take(SHORT) }
        return when {
            refs.isEmpty() && remote == null -> {
                Source(emptyList())
            }

            lacking.isNotEmpty() -> {
                failure(
                    "${update.remoteRef}: the remote has $lacking, which this clone lacks. $FETCH"
                )
            }

            known.isEmpty() -> {
                failure("${update.remoteRef}: $name names no default branch, so [review] is unknown.")
            }

            else -> {
                Source(known)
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

    private fun failure(message: String): Source = Source(emptyList(), message)

    private companion object {
        const val SHORT = 12
        const val FETCH = "Run git fetch, and push again."
        private val DEFAULT_REFS = listOf("HEAD", "refs/heads/main", "refs/heads/master")

        fun zero(commit: String): Boolean = commit.all { it == '0' }
    }
}

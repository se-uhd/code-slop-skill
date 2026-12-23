package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.check.row
import de.seuhd.codeslop.cli.util.Git
import java.nio.file.Path

/**
 * The remote commits that `check-push` reads for a push (ADR 009): the commit of the ref and of the default branch.
 * The stricter configuration and pin of the two apply, so that an old ref cannot weaken the rules, and the pushed
 * commits start after them. The check stops when the clone lacks one of these commits. Only a push to a remote without
 * refs is a first push. The default branch is the first of HEAD, main, and master ([default]): in the refs that the
 * remote advertises for `check-push`, and in `refs/remotes/<remote>/` for the hooks ([defaults]).
 */
class RemoteCommits(
    private val trees: Trees
) {
    private val advertised = mutableMapOf<String, Map<String, String>?>()

    /**
     * The remote commits for the check of one update: the commit of the ref and of the default branch, or none for a
     * first push. Their configurations apply, and the pushed commits start after them. The row of a [failure] stops the
     * check.
     */
    data class Source(
        val commits: List<String>,
        val failure: String? = null
    )

    /** The [Source] for [update] from the refs that the remote [url] advertises. */
    fun source(
        update: PushCheck.Update,
        url: String
    ): Source =
        advertised(url)?.let { source(update, it, url) }
            ?: failure(
                UNREACHABLE,
                "[review] is unknown, because git ls-remote ${redacted(url)} failed.",
                update.remoteRef
            )

    /**
     * The [Source] for [update] on the remote [name], given its [refs] by ref name as the remote advertises them, such
     * as the refs in `refs/remotes/` before a push.
     */
    fun source(
        update: PushCheck.Update,
        refs: Map<String, String>,
        name: String
    ): Source {
        val remote = update.remote.takeUnless(::zero)
        val known = listOfNotNull(remote, default(refs)).distinct()
        val lacking = known.filterNot(trees::exists).joinToString { it.take(SHORT) }
        return when {
            refs.isEmpty() && remote == null -> {
                Source(emptyList())
            }

            lacking.isNotEmpty() -> {
                failure(MISSING_COMMITS, "the remote has $lacking, which this clone lacks. $FETCH", update.remoteRef)
            }

            known.isEmpty() -> {
                failure(
                    NO_DEFAULT_BRANCH,
                    "[review] is unknown, because the refs of ${redacted(name)} include no default branch.",
                    update.remoteRef
                )
            }

            else -> {
                Source(known)
            }
        }
    }

    /** The commits of the refs that [remote] advertises, by ref name, or null where `git ls-remote` fails. */
    fun advertised(remote: String): Map<String, String>? {
        if (remote in advertised) return advertised[remote]
        return advertised.getOrPut(remote) {
            Git
                .run(trees.root, "ls-remote", remote)
                ?.lines()
                ?.mapNotNull { line -> line.split('\t').takeIf { it.size == 2 }?.let { it[1] to it[0] } }
                ?.filterNot { (ref, _) -> ref.endsWith("^{}") }
                ?.toMap()
        }
    }

    private fun failure(
        kind: String,
        message: String,
        ref: String
    ): Source = Source(emptyList(), row(kind, message, ref))

    companion object {
        // External: https://docs.kernel.org/process/submitting-patches.html a commit ID shortened to its
        // first 12 characters
        private const val SHORT = 12
        private const val FETCH = "Run git fetch, and push again."
        private const val UNREACHABLE = "unreachable-remote"
        private const val MISSING_COMMITS = "missing-remote-commits"
        private const val NO_DEFAULT_BRANCH = "remote-without-default-branch"
        private const val HEAD = "HEAD"
        private val LOCAL = mapOf("GIT_NO_LAZY_FETCH" to "1")
        private val USER_INFO = Regex("://[^/@]*@")

        /**
         * The refs of a remote, named as the remote advertises them, from which [default] takes the default branch, in
         * this order.
         */
        val DEFAULT_REFS = listOf(HEAD, "refs/heads/main", "refs/heads/master")

        /** The commit of the default branch in [refs], by ref name: the first of [DEFAULT_REFS] in them. */
        fun default(refs: Map<String, String>): String? = DEFAULT_REFS.firstNotNullOfOrNull { refs[it] }

        /**
         * The refs in `refs/remotes/<remote>/` of the repository of [root], by ref name as the remote advertises them,
         * such as `refs/heads/main` for `refs/remotes/<remote>/main`.
         */
        fun tracking(
            root: Path,
            remote: String
        ): Map<String, String> {
            val prefix = "refs/remotes/$remote/"
            return local(root, listOf("for-each-ref", "--format=%(refname)%09%(objectname)", prefix))
                ?.lines()
                ?.mapNotNull { line -> line.split('\t').takeIf { it.size == 2 } }
                ?.associate { (name, commit) ->
                    name.removePrefix(prefix).let { if (it == HEAD) it else "refs/heads/$it" } to commit
                }.orEmpty()
        }

        /** The commit of the default branch of each remote of the repository of [root] by [default], by remote. */
        fun defaults(root: Path): Map<String, String> =
            local(root, listOf("remote"))
                ?.lines()
                ?.filter { it.isNotBlank() }
                .orEmpty()
                .mapNotNull { remote -> default(tracking(root, remote))?.let { remote to it } }
                .toMap()

        /** [url] without its user information, such as the token in `https://user:token@host/repo.git`. */
        fun redacted(url: String): String = USER_INFO.replace(url, "://")

        /**
         * A runner of Git in [dir] that reads only the objects in the clone, without a fetch of a missing object, or
         * with [fetch] as Git reads them by default.
         */
        fun reader(
            dir: Path,
            fetch: Boolean = false
        ): (List<String>) -> Git.Output? = { Git.exec(dir, it, env = if (fetch) emptyMap() else LOCAL) }

        // ADR-009 a Git call of the hooks reads only the objects in the clone, without a fetch of a missing object, so
        // that no hook waits for a remote
        internal fun local(
            dir: Path,
            args: List<String>
        ): String? = Git.exec(dir, args, env = LOCAL)?.takeIf { it.code == 0 }?.text

        private fun zero(commit: String): Boolean = commit.all { it == '0' }
    }
}

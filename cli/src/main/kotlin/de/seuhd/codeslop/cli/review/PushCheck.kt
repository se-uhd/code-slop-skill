package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.ConfigException
import de.seuhd.codeslop.cli.util.Git
import java.nio.file.Path

/**
 * The `check-review` command (ADR 016). For each ref of a push, it reads `[review]` from the remote commit that
 * [RemoteCommits] names. With `required = true`, it uses [Coverage] to check that the review records cover each pushed
 * commit. A pushed commit is a commit that is missing from the ref, the default branch, and every remote in
 * `[review] remotes`. With [local], as for the hooks, it reads no object that the clone lacks, and the commits of
 * `[review] remotes` from `refs/remotes/`.
 */
class PushCheck(
    private val root: Path,
    private val local: Boolean = false
) {
    private val trees = Trees(root)
    private val store = RecordStore(trees)
    private val git = RemoteCommits.reader(root, fetch = !local)

    /** The remote commits from which the check reads `[review]`. */
    val remotes = RemoteCommits(trees)

    /** A line that `pre-push` reads on standard input: the local ref and commit, and the remote ref and commit. */
    data class Update(
        val localRef: String,
        val local: String,
        val remoteRef: String,
        val remote: String
    ) {
        companion object {
            /** The updates in [text], the standard input of `pre-push`. */
            fun parse(text: String): List<Update> =
                text
                    .lines()
                    .map { it.trim().split(Regex("""\s+""")) }
                    .filter { it.size == FIELDS }
                    .map { Update(it[0], it[1], it[2], it.last()) }

            private const val FIELDS = 4
        }
    }

    /** Checks the [updates] of a push to the remote [url]. */
    fun check(
        updates: List<Update>,
        url: String
    ): CheckResult = updates.fold(CheckResult()) { sum, update -> sum + update(update) { remotes.source(update, url) } }

    /** Checks [update] of a push to the remote [name], given the commits of its [refs] before the push, by ref name. */
    fun check(
        update: Update,
        refs: Map<String, String>,
        name: String
    ): CheckResult = update(update) { remotes.source(update, refs, name) }

    /**
     * Checks the commits in the range `<base>..<head>` with the configuration of the base. With the commits [also],
     * such as the default branches for the reminder, it takes the stricter one of all.
     */
    fun range(
        range: String,
        also: List<String> = emptyList()
    ): CheckResult {
        val local = trees.commit(range.substringAfter(".."))
        val remote = trees.commit(range.substringBefore(".."))
        return if (local == null || remote == null) {
            CheckResult(failures = listOf("$range does not name two commits in $root."))
        } else {
            check(Update(range, local, range, remote), RemoteCommits.Source(listOf(remote)), also)
        }
    }

    private fun update(
        update: Update,
        read: () -> RemoteCommits.Source
    ): CheckResult {
        val refs = listOf(update.localRef, update.remoteRef).any { it.startsWith(LOCAL_PREFIX) }
        return when {
            zero(update.local) -> {
                CheckResult()
            }

            refs -> {
                CheckResult(violations = listOf(Violation(update.remoteRef, null, LOCAL_REFS)))
            }

            else -> {
                val source = read()
                source.failure?.let { CheckResult(failures = listOf(it)) } ?: check(update, source)
            }
        }
    }

    // ADR-016 the commits [also] add their configuration, but not their commits to those that the push excludes
    private fun check(
        update: Update,
        source: RemoteCommits.Source,
        also: List<String> = emptyList()
    ): CheckResult {
        val commits =
            (
                source.commits.ifEmpty {
                    listOfNotNull(
                        revList(update.local, emptyList()).firstOrNull(::configured)
                    )
                } + also
            ).distinct()
        val configs = commits.map { Config.committed(root, it, git) }
        val review =
            runCatching { commits.zip(configs).map { (commit, config) -> review(commit, config) } }
                .getOrElse { e ->
                    if (e !is ConfigException) throw e
                    return CheckResult(failures = listOfNotNull(e.message))
                }.reduceOrNull(ReviewConfig::stricter) ?: ReviewConfig(Config.EMPTY)
        val excluded = source.commits + review.remotes.flatMap { refs(it).values.filter(trees::exists) }
        val pushed = if (review.required) revList(update.local, excluded) else emptyList()
        return if (pushed.isEmpty()) CheckResult() else covered(update, pushed, excluded, configs, review)
    }

    private fun covered(
        update: Update,
        pushed: List<String>,
        excluded: List<String>,
        configs: List<Config>,
        review: ReviewConfig
    ): CheckResult {
        val exempt = ExemptChanges(trees, configs, review)
        val (valid, invalid) = store.all()
        val witnessed = if (review.witnessed) valid.filter { it.witnessed } else valid
        val limits = FixLimits(trees, store, review)
        val records = witnessed.filter { it.kind != ReviewRecord.SHORT || limits.withinShort(it, witnessed) }
        val boundary =
            (
                revList(
                    update.local,
                    excluded,
                    boundary = true
                ) + listOfNotNull(update.remote.takeUnless(::zero)?.takeIf(trees::exists))
            ).distinct()
        val roots = pushed.any { trees.parents(it).isEmpty() }
        val starts = boundary.mapNotNull(trees::tree).toSet() + listOfNotNull(trees.emptyTree.takeIf { roots })
        val result = Coverage(trees, records, exempt::exempt).check(starts, boundary, pushed)
        val over = (witnessed - records.toSet()).map { "The short review ${it.id.take(SHORT)} $OVER" }
        val chained = { tree: String -> limits.since(tree, records) }
        return PushReport(trees, update.remoteRef, review, chained).report(pushed, result) +
            CheckResult(
                notes =
                    invalid.map { "The review record ${it.id.take(SHORT)} ${it.reason}, so check-review ignores it." } +
                        over.takeIf { result.uncovered.isNotEmpty() }.orEmpty()
            )
    }

    // ADR-016 the [review] of the configuration [config] of [commit]. A configuration that Git cannot read or that is
    // not TOML throws, as one with a value of the wrong type does, so that the check stops and names the commit
    private fun review(
        commit: String,
        config: Config
    ): ReviewConfig {
        val short = commit.take(SHORT)
        if (config === Config.UNREADABLE || config === Config.INVALID) {
            throw ConfigException("$short: ${if (config === Config.UNREADABLE) UNREADABLE else INVALID}")
        }
        return runCatching { ReviewConfig(config) }.getOrElse { e ->
            throw if (e is ConfigException) ConfigException("$short: ${e.message}") else e
        }
    }

    // ADR-016 the commits of a remote of [review] remotes, by ref name: from the clone for the hooks, which read no
    // remote
    private fun refs(remote: String): Map<String, String> =
        if (local) RemoteCommits.tracking(root, remote) else remotes.advertised(remote).orEmpty()

    private fun configured(commit: String): Boolean =
        Config.committed(root, commit, git).value(ReviewConfig.TABLE) != null

    private fun revList(
        local: String,
        excluded: List<String>,
        boundary: Boolean = false
    ): List<String> {
        val args =
            if (boundary) {
                listOf("rev-list", "--boundary", "--stdin")
            } else {
                listOf("rev-list", "--topo-order", "--reverse", "--stdin")
            }
        val lines =
            Git
                .exec(root, args, input = (listOf(local) + excluded.map { "^$it" }).joinToString("\n"))
                ?.takeIf { it.code == 0 }
                ?.text
                ?.lines()
                .orEmpty()
        return if (boundary) {
            lines.filter { it.startsWith("-") }.map { it.removePrefix("-") }
        } else {
            lines.filter { it.isNotEmpty() }
        }
    }

    private fun zero(commit: String): Boolean = commit.all { it == '0' }

    private companion object {
        const val SHORT = 12
        const val LOCAL_PREFIX = "refs/code-slop/"
        const val LOCAL_REFS =
            "refs/code-slop/ holds the refs of the review records, which belong to this clone and must not be pushed."
        const val OVER =
            "does not cover any commit, because its chain since the last full review has [review] short-lines or " +
                "more changed lines."
        const val UNREADABLE =
            "Git cannot read the configuration of this commit in this clone, so [review] is unknown. Run git fetch, " +
                "and check again."
        const val INVALID = "the configuration of this commit is not TOML, so [review] is unknown."
    }
}

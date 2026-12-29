package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.Issue
import de.seuhd.codeslop.cli.check.row
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.ConfigException
import de.seuhd.codeslop.cli.util.Git
import java.nio.file.Path

/**
 * The command `check-push` for a push or a range (ADR 009). For each ref of a push, it reads `[review]` from the
 * remote commit that [RemoteCommits] names. With `required = true`, [PushReport] decides whether the review records
 * cover the pushed tip (ADR 027), and without the key, a note says that the check read no record. A pushed commit is a
 * commit that is missing from the ref, the default branch, and every remote in `[review] remotes`.
 */
class PushCheck(
    private val root: Path
) {
    private val trees = Trees(root)
    private val store = RecordStore(trees)
    private val git = RemoteCommits.reader(root, fetch = true)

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

            // External: https://git-scm.com/docs/githooks#_pre_push a line of the standard input holds the local ref,
            // its object name, the remote ref, and its object name
            private const val FIELDS = 4
        }
    }

    /** Checks the [updates] of a push to the remote [url]. The result holds equal notes of several updates once. */
    fun check(
        updates: List<Update>,
        url: String
    ): CheckResult =
        updates
            .fold(CheckResult()) { sum, update -> sum + update(update) { remotes.source(update, url) } }
            .let { it.copy(notes = it.notes.distinct()) }

    /** Checks the commits in the range `<base>..<head>` with the configuration of the base. */
    fun range(range: String): CheckResult {
        val local = trees.commit(range.substringAfter(".."))
        val remote = trees.commit(range.substringBefore(".."))
        return if (local == null || remote == null) {
            CheckResult(failures = listOf(row(INVALID_RANGE, "$range does not name two commits in $root.")))
        } else {
            check(Update(range, local, range, remote), RemoteCommits.Source(listOf(remote)))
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
                CheckResult(issues = listOf(Issue(update.remoteRef, null, LOCAL_REFS, kind = PUSHED_REFS)))
            }

            else -> {
                val source = read()
                source.failure?.let { CheckResult(failures = listOf(it)) } ?: check(update, source)
            }
        }
    }

    private fun check(
        update: Update,
        source: RemoteCommits.Source
    ): CheckResult {
        val first = if (source.commits.isEmpty()) revList(update.local, emptyList()).firstOrNull(::configured) else null
        val commits = (source.commits + listOfNotNull(first)).distinct()
        val configs = commits.map { Config.committed(root, it, git) }
        val review =
            runCatching {
                commits.zip(configs).map { [commit, config] -> review(commit, config) }
            }.getOrElse { e ->
                if (e !is ConfigException) throw e
                return CheckResult(failures = listOf(row(e.kind, e.message)))
            }.reduceOrNull(ReviewConfig::stricter) ?: ReviewConfig(Config.EMPTY)
        val excluded = source.commits + review.remotes.flatMap { refs(it).values.filter(trees::exists) }
        val pushed = if (review.required) revList(update.local, excluded) else emptyList()
        val unset = configs.all { it.value(ReviewConfig.REQUIRED) == null }
        return when {
            unset -> CheckResult(notes = listOf(row(UNSET, NO_REVIEW)))
            pushed.isEmpty() -> CheckResult()
            else -> covered(update, pushed, excluded, configs, review)
        }
    }

    // ADR-027 a record may start at the tree of the commit of the ref on the remote, of a commit that the remote holds
    // and that a pushed commit has as its parent, or at the empty tree when a pushed commit has no parent
    private fun covered(
        update: Update,
        pushed: List<String>,
        excluded: List<String>,
        configs: List<Config>,
        review: ReviewConfig
    ): CheckResult {
        val [records, invalid] = store.all()
        val remote = listOfNotNull(update.remote.takeUnless(::zero)?.takeIf(trees::exists))
        val boundary = (remote + revList(update.local, excluded, boundary = true)).distinct()
        trees.load(pushed + boundary)
        val roots = pushed.any { trees.parents(it).isEmpty() }
        val starts = boundary + listOfNotNull(trees.emptyTree.takeIf { roots })
        val exempt = ExemptChanges(trees, configs, review)
        return PushReport(trees, update.remoteRef, review, exempt).report(update.local, starts, records) +
            CheckResult(
                notes =
                    invalid.map {
                        row(
                            INVALID_RECORD,
                            "The check ignores the review record ${RecordStore.short(it.id)}, because it ${it.reason}."
                        )
                    }
            )
    }

    // ADR-009 the [review] of the configuration [config] of [commit]. A configuration that Git cannot read or that is
    // not TOML throws, as one with a value of the wrong type does, so that the check stops and names the commit
    private fun review(
        commit: String,
        config: Config
    ): ReviewConfig {
        val short = commit.take(SHORT)
        val unusable =
            when {
                config === Config.UNREADABLE -> UNREADABLE_CONFIGURATION to UNREADABLE
                config === Config.INVALID -> INVALID_CONFIGURATION to INVALID
                else -> null
            }
        if (unusable != null) throw ConfigException("$short: ${unusable.second}", unusable.first)
        return runCatching { ReviewConfig(config) }.getOrElse { e ->
            throw if (e is ConfigException) ConfigException("$short: ${e.message}", e.kind) else e
        }
    }

    private fun refs(remote: String): Map<String, String> = remotes.advertised(remote).orEmpty()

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
                .exec(root, args, input = (listOf(local) + excluded.map { "^$it" }).joinToString("\n").toByteArray())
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
        // External: https://docs.kernel.org/process/submitting-patches.html a commit ID shortened to its
        // first 12 characters
        const val SHORT = 12
        const val LOCAL_PREFIX = "refs/code-slop/"
        const val LOCAL_REFS =
            "refs/code-slop/ holds the refs of the review records, which belong to this clone and must not be pushed."
        const val UNREADABLE =
            "[review] is unknown, because Git cannot read the configuration of this commit in this clone. Run git " +
                "fetch, and check again."
        const val INVALID = "[review] is unknown, because the configuration of this commit is not TOML."
        const val NO_REVIEW =
            "A pushed ref passes without a check of its review records, because no configuration that applies to it " +
                "sets [review] required. Set the key to true to require a review of each push, or to false to turn " +
                "off this note."
        const val UNSET = "missing-setting"
        const val INVALID_RANGE = "invalid-commit-range"
        const val PUSHED_REFS = "push-of-code-slop-refs"
        const val INVALID_RECORD = "invalid-review-record"
        const val UNREADABLE_CONFIGURATION = "unreadable-configuration-file"
        const val INVALID_CONFIGURATION = "invalid-configuration"
    }
}

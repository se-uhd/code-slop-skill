package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.ConfigException
import de.seuhd.codeslop.cli.util.Git
import de.seuhd.codeslop.cli.util.GitFacts
import java.nio.file.Path

/**
 * The command `check-review` (ADR 016): For each ref of a push, it reads `[review]` from the commit of the remote that
 * [RemoteCommits] names. With `required = true`, it checks with [Coverage] that the review records cover each pushed
 * commit. A pushed commit is a commit that neither the ref, the default branch, nor a remote of `[review] remotes` has.
 * The records are in the common Git directory that [facts] give.
 */
class PushCheck(
    private val root: Path,
    facts: GitFacts = GitFacts()
) {
    private val trees = Trees(root)
    private val store = RecordStore(trees, facts)

    /** The commits of the remotes of the push, from which the check reads. */
    val remotes = RemoteCommits(trees)

    /** A line of the standard input of `pre-push`: the local ref and commit, and the remote ref and commit. */
    data class Update(
        val localRef: String,
        val local: String,
        val remoteRef: String,
        val remote: String
    ) {
        companion object {
            /** The updates of the lines of `pre-push`. */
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

    /** Checks [update] of a push to the remote [name], which had the refs [refs] by the name of each ref before it. */
    fun check(
        update: Update,
        refs: Map<String, String>,
        name: String
    ): CheckResult = update(update) { remotes.source(update, refs, name) }

    /** Checks the commits of the range `<base>..<head>`, with the configuration of the base. */
    fun range(range: String): CheckResult {
        val local = trees.commit(range.substringAfter(".."))
        val remote = trees.commit(range.substringBefore(".."))
        return if (local == null || remote == null) {
            CheckResult(failures = listOf("$range names no two commits of $root."))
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
                CheckResult(violations = listOf(Violation(update.remoteRef, null, LOCAL_REFS)))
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
        val commits =
            source.commits.ifEmpty {
                listOfNotNull(
                    revList(update.local, emptyList()).firstOrNull(::configured)
                )
            }
        val configs = commits.map { Config.committed(root, it) }
        val review =
            runCatching { configs.map { ReviewConfig(it) }.reduceOrNull(ReviewConfig::stricter) }.getOrElse { e ->
                if (e !is ConfigException) throw e
                return CheckResult(failures = listOf("${commits.joinToString { it.take(SHORT) }}: ${e.message}"))
            } ?: ReviewConfig(Config.EMPTY)
        val advertised = review.remotes.flatMap { remotes.advertised(it).values }
        val known = trees.commits(advertised)
        val excluded = source.commits + advertised.filter { known[it] != null }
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
                ) + listOfNotNull(known(update.remote))
            ).distinct()
        trees.load(boundary + pushed)
        val roots = pushed.any { trees.parents(it).isEmpty() }
        val starts = boundary.mapNotNull(trees::tree).toSet() + listOfNotNull(trees.emptyTree.takeIf { roots })
        val result = Coverage(trees, records, exempt::exempt).check(starts, boundary, pushed)
        val over = (witnessed - records.toSet()).map { "The short review ${it.id.take(SHORT)} $OVER" }
        val chained = { tree: String -> limits.since(tree, records) }
        return PushReport(trees, update.remoteRef, review, chained).report(pushed, result) +
            CheckResult(
                notes =
                    invalid.map { "The review record ${it.id.take(SHORT)} ${it.reason}, so the check leaves it out." } +
                        over.takeIf { result.uncovered.isNotEmpty() }.orEmpty()
            )
    }

    private fun configured(commit: String): Boolean = Config.committed(root, commit).value(ReviewConfig.TABLE) != null

    private fun known(commit: String): String? = commit.takeUnless(::zero)?.takeIf { trees.commit(it) != null }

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
        const val LOCAL_REFS = "refs/code-slop/ holds the refs of the review records, which stay in this clone."
        const val OVER =
            "covers no commit, because its chain since the last full review has [review] short-lines or more lines."
    }
}

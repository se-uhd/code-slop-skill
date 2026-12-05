package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.ConfigException
import de.seuhd.codeslop.cli.util.Git
import java.nio.file.Path

/**
 * The command `check-review` (ADR 016): For each ref of a push, it reads `[review]` from the commit of the remote, and
 * with `required = true` it checks with [Coverage] that the review records cover each pushed commit. A pushed commit
 * is a commit that neither the remote of the push nor a remote of `[review] remotes` advertises. A new ref reads the
 * configuration from the default branch of the remote, and the first push from the first commit that sets `[review]`.
 */
class PushCheck(
    private val root: Path
) {
    private val trees = Trees(root)
    private val store = RecordStore(trees)
    private val advertised = mutableMapOf<String, Map<String, String>>()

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

    /** The commit from which the check of [update] reads the configuration, or null for the first push. */
    fun configCommit(
        update: Update,
        url: String?
    ): String? = known(update.remote) ?: url?.let { advertised(it)["HEAD"] }?.takeIf(trees::exists)

    /** Checks the [updates] of a push to the remote [url]. */
    fun check(
        updates: List<Update>,
        url: String
    ): CheckResult = updates.fold(CheckResult()) { sum, update -> sum + update(update, url) }

    /** Checks the commits of the range `<base>..<head>`, with the configuration of the base. */
    fun range(range: String): CheckResult {
        val local = trees.commit(range.substringAfter(".."))
        val remote = trees.commit(range.substringBefore(".."))
        return if (local == null || remote == null) {
            CheckResult(failures = listOf("$range names no two commits of $root."))
        } else {
            check(Update(range, local, range, remote), remote, listOf(remote))
        }
    }

    private fun update(
        update: Update,
        url: String
    ): CheckResult {
        val refs = listOf(update.localRef, update.remoteRef).any { it.startsWith(LOCAL_PREFIX) }
        val missing = !zero(update.remote) && known(update.remote) == null
        val fetch = "${update.remoteRef}: the remote has ${update.remote.take(
            SHORT
        )}, which this clone lacks. Run git fetch."
        return when {
            zero(update.local) -> {
                CheckResult()
            }

            refs -> {
                CheckResult(violations = listOf(Violation(update.remoteRef, null, LOCAL_REFS)))
            }

            else -> {
                val excluded = advertised(url).values.filter(trees::exists) + listOfNotNull(known(update.remote))
                check(update, configCommit(update, url), excluded) +
                    CheckResult(notes = listOfNotNull(fetch.takeIf { missing }))
            }
        }
    }

    private fun check(
        update: Update,
        configCommit: String?,
        advertised: List<String>
    ): CheckResult {
        val commit = configCommit ?: revList(update.local, advertised).firstOrNull(::configured)
        val config = commit?.let { Config.committed(root, it) } ?: Config.EMPTY
        val review =
            runCatching { ReviewConfig(config) }.getOrElse { e ->
                if (e !is ConfigException) throw e
                return CheckResult(failures = listOf("${commit?.take(SHORT)}: ${e.message}"))
            }
        val excluded = advertised + review.remotes.flatMap { advertised(it).values.filter(trees::exists) }
        val pushed = if (review.required) revList(update.local, excluded) else emptyList()
        return if (pushed.isEmpty()) CheckResult() else covered(update, pushed, excluded, config, review)
    }

    private fun covered(
        update: Update,
        pushed: List<String>,
        excluded: List<String>,
        config: Config,
        review: ReviewConfig
    ): CheckResult {
        val (valid, invalid) = store.all()
        val records = if (review.witnessed) valid.filter { it.witnessed } else valid
        val boundary =
            (
                revList(
                    update.local,
                    excluded,
                    boundary = true
                ) + listOfNotNull(known(update.remote))
            ).distinct()
        val roots = pushed.any { trees.parents(it).isEmpty() }
        val starts = boundary.mapNotNull(trees::tree).toSet() + listOfNotNull(trees.emptyTree.takeIf { roots })
        val result = Coverage(trees, records, ExemptChanges(trees, config)::exempt).check(starts, boundary, pushed)
        return PushReport(trees, update.remoteRef, review).report(pushed, result) +
            CheckResult(
                notes =
                    invalid.map {
                        "The review record ${it.id.take(
                            SHORT
                        )} ${it.reason}, so the check leaves it out."
                    }
            )
    }

    private fun configured(commit: String): Boolean = Config.committed(root, commit).value(ReviewConfig.TABLE) != null

    private fun known(commit: String): String? = commit.takeUnless(::zero)?.takeIf(trees::exists)

    private fun revList(
        local: String,
        excluded: List<String>,
        boundary: Boolean = false
    ): List<String> {
        val args =
            if (boundary) {
                listOf(
                    "rev-list",
                    "--boundary",
                    "--stdin"
                )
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
            lines
                .filter {
                    it.startsWith("-")
                }.map { it.removePrefix("-") }
        } else {
            lines.filter { it.isNotEmpty() }
        }
    }

    private fun advertised(remote: String): Map<String, String> =
        advertised.getOrPut(remote) {
            Git
                .run(root, "ls-remote", remote)
                ?.lines()
                ?.mapNotNull { line -> line.split('\t').takeIf { it.size == 2 }?.let { it[1] to it[0] } }
                ?.filterNot { (ref, _) -> ref.endsWith("^{}") }
                ?.toMap()
                .orEmpty()
        }

    private fun zero(commit: String): Boolean = commit.all { it == '0' }

    private companion object {
        const val SHORT = 12
        const val LOCAL_PREFIX = "refs/code-slop/"
        const val LOCAL_REFS = "refs/code-slop/ holds the refs of the review records, which stay in this clone."
    }
}

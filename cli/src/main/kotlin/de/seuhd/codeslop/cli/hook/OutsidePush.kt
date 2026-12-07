package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.review.PushCheck
import de.seuhd.codeslop.cli.util.Git
import de.seuhd.codeslop.cli.util.GitFacts
import de.seuhd.codeslop.cli.util.GitObjects
import java.nio.file.Path

/**
 * A push from a clone outside the project to a URL of a remote of the project (ADR 016). Git runs the hooks of that
 * clone, not the ones of the project, so the guard checks the push against the records of the project before the call.
 * It fetches the pushed commits into the project without a ref and runs the check of `check-review` on the updates of
 * the push ([PushCheck]). A form whose updates the guard cannot read goes to the user.
 */
class OutsidePush(
    private val project: Path,
    private val facts: GitFacts = GitFacts()
) {
    private val pushCheck by lazy { PushCheck(project, facts) }

    /** The outcome for one push: [refusals] from the check, [questions] for the user, and [notes] for the agent. */
    data class Outcome(
        val refusals: List<String> = emptyList(),
        val questions: List<String> = emptyList(),
        val notes: List<String> = emptyList()
    )

    /**
     * The outcome of the push [git] from the repository that holds [directory], a clone with or without a worktree, or
     * null when it pushes to no remote of the project. [alone] says whether the line runs nothing but the push. A push
     * whose URLs Git does not give goes to the user.
     */
    fun check(
        directory: Path,
        git: GitCommand,
        alone: Boolean
    ): Outcome? {
        val clone =
            facts.toplevel(directory) ?: Git.run(directory, "rev-parse", "--absolute-git-dir")?.let(Path::of)
                ?: return null
        // ADR-016 every URL that the push reaches, as Git resolves the remote or the URL of the line
        val ours =
            facts
                .remotes(project)
                .urls
                .map { GitUrls.normal(it, project) }
                .toSet()
        val urls = if (ours.isEmpty()) emptyList() else facts.pushUrls(clone, git.remote ?: defaultRemote(clone))
        val url = urls?.firstOrNull { GitUrls.normal(it, clone) in ours }
        return when {
            urls == null -> Outcome(questions = listOf("the guard cannot read the URLs of the push from $clone"))
            url == null -> null
            else -> checked(clone, GitUrls.absolute(url, clone), git, alone)
        }
    }

    private fun checked(
        clone: Path,
        url: String,
        git: GitCommand,
        alone: Boolean
    ): Outcome {
        val label = "the push from the clone $clone to $url, a remote of the project"
        val updates = updates(clone, url, git)
        val question =
            when {
                updates == null -> "$label has a form whose refs the guard cannot read"
                !alone -> "$label runs in a line with other commands"
                !fetched(clone, updates) -> "$label has commits that the project cannot fetch"
                else -> null
            }
        if (question != null || updates == null) return Outcome(questions = listOfNotNull(question))
        val result = pushCheck.check(updates, url)
        return Outcome(refusals = messages(result).map { "$label: $it" }, notes = result.notes)
    }

    private fun messages(result: CheckResult): List<String> = result.violations.map { it.toString() } + result.failures

    private fun defaultRemote(clone: Path): String {
        val config = facts.config(clone)
        val branch = Git.run(clone, "symbolic-ref", "-q", "--short", "HEAD")
        return listOfNotNull(
            branch?.let { config.get("branch.$it.pushRemote") },
            config.get("remote.pushDefault"),
            branch?.let { config.get("branch.$it.remote") }
        ).firstOrNull() ?: ORIGIN
    }

    private fun updates(
        clone: Path,
        url: String,
        git: GitCommand
    ): List<PushCheck.Update>? {
        val whole = git.options.any { it.substringBefore('=').substringBefore(' ') in WHOLE }
        // ADR-016 without a refspec, only the default of push.default simple or current pushes the current branch
        val configured =
            git.refspecs.isEmpty() &&
                facts.config(clone).let { config ->
                    config.get("push.default") !in DEFAULTS ||
                        config.all("remote.${git.remote ?: defaultRemote(clone)}.push").isNotEmpty()
                }
        val specs = git.refspecs.ifEmpty { listOfNotNull(Git.run(clone, "symbolic-ref", "-q", "HEAD")) }
        val advertised = pushCheck.remotes.advertised(url)
        val sources = specs.map { it.removePrefix("+").substringBefore(':') }
        val commits = GitObjects.named(clone, sources.filter { it.isNotEmpty() && '*' !in it }.map { "$it^{commit}" })
        val updates = specs.map { update(clone, it, advertised) { source -> commits["$source^{commit}"] } }
        return updates.takeUnless { whole || configured || specs.isEmpty() || null in it }?.filterNotNull()
    }

    private fun update(
        clone: Path,
        spec: String,
        advertised: Map<String, String>,
        commit: (String) -> String?
    ): PushCheck.Update? {
        val source = spec.removePrefix("+").substringBefore(':')
        val target = spec.substringAfter(':', "").takeIf { ':' in spec }
        val local = source.takeUnless { it.isEmpty() || '*' in it }?.let(commit)
        val name =
            local
                ?.let { Git.run(clone, "rev-parse", "--symbolic-full-name", source) }
                ?.takeIf { it.startsWith("refs/") }
        val ref =
            when {
                target == null -> name
                target.startsWith("refs/") -> target
                else -> "refs/heads/$target"
            }
        return if (local == null ||
            ref == null
        ) {
            null
        } else {
            PushCheck.Update(name ?: source, local, ref, advertised[ref] ?: ZERO)
        }
    }

    private fun fetched(
        clone: Path,
        updates: List<PushCheck.Update>
    ): Boolean {
        val present = GitObjects.named(project, updates.map { "${it.local}^{commit}" })
        val fetch = arrayOf("fetch", "--quiet", "--no-tags", "--no-write-fetch-head", clone.toString())
        return updates.all { present["${it.local}^{commit}"] != null || Git.run(project, *fetch, it.local) != null }
    }

    private companion object {
        const val ORIGIN = "origin"
        const val ZERO = "0000000000000000000000000000000000000000"
        private val WHOLE = setOf("--all", "--branches", "--tags", "--mirror", "--delete", "-d", "--prune")
        private val DEFAULTS = setOf(null, "simple", "current")
    }
}

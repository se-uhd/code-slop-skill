package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.review.PushCheck
import de.seuhd.codeslop.cli.util.Git
import java.nio.file.Path

/**
 * A push from a clone outside the project to a URL of a remote of the project (ADR 016). Git runs the hooks of that
 * clone, not the ones of the project, so the guard checks the push against the records of the project before the call.
 * It fetches the pushed commits into the project without a ref and runs the check of `check-review` on the updates of
 * the push ([PushCheck]). A form whose updates the guard cannot read goes to the user.
 */
class OutsidePush(
    private val project: Path
) {
    /** The outcome for one push: [refusals] from the check, [questions] for the user, and [notes] for the agent. */
    data class Outcome(
        val refusals: List<String> = emptyList(),
        val questions: List<String> = emptyList(),
        val notes: List<String> = emptyList()
    )

    /**
     * The outcome of the push [git] from the repository that holds [directory], a clone with or without a worktree, or
     * null when it pushes to no remote of the project. [alone] says whether the line runs nothing but the push.
     */
    fun check(
        directory: Path,
        git: GitCommand,
        alone: Boolean
    ): Outcome? {
        val clone = Git.toplevel(directory) ?: Git.run(directory, "rev-parse", "--absolute-git-dir")?.let(Path::of)
        val ours = urls(project, ::projectUrls).toSet()
        val url = clone?.let { from -> pushUrls(from, git.remote).firstOrNull { GitUrls.normal(it, from) in ours } }
        return if (clone == null || url == null) null else checked(clone, GitUrls.absolute(url, clone), git, alone)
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
                !updates.all { fetch(clone, it.local) } -> "$label has commits that the project cannot fetch"
                else -> null
            }
        if (question != null || updates == null) return Outcome(questions = listOfNotNull(question))
        val result = PushCheck(project).check(updates, url)
        return Outcome(refusals = messages(result).map { "$label: $it" }, notes = result.notes)
    }

    private fun messages(result: CheckResult): List<String> = result.violations.map { it.toString() } + result.failures

    // ADR-016 every URL that the push reaches: each push URL of a remote, or a URL of the line after insteadOf
    private fun pushUrls(
        clone: Path,
        remote: String?
    ): List<String> {
        val name = remote ?: defaultRemote(clone)
        val named = Git.run(clone, "remote", "get-url", "--push", "--all", name)?.lines()?.filter { it.isNotBlank() }
        return named ?: listOfNotNull(Git.run(clone, "ls-remote", "--get-url", name) ?: name)
    }

    private fun projectUrls(name: String): List<String> =
        listOf(listOf("--all"), listOf("--push", "--all")).flatMap { args ->
            Git.run(project, *(listOf("remote", "get-url") + args + name).toTypedArray())?.lines().orEmpty()
        }

    private fun urls(
        base: Path,
        of: (String) -> List<String>
    ): List<String> =
        Git
            .run(base, "remote")
            ?.lines()
            ?.filter { it.isNotBlank() }
            ?.flatMap(of)
            ?.map { GitUrls.normal(it, base) }
            .orEmpty()

    private fun defaultRemote(clone: Path): String {
        val branch = Git.run(clone, "symbolic-ref", "-q", "--short", "HEAD")
        return listOfNotNull(
            branch?.let { Git.run(clone, "config", "--get", "branch.$it.pushRemote") },
            Git.run(clone, "config", "--get", "remote.pushDefault"),
            branch?.let { Git.run(clone, "config", "--get", "branch.$it.remote") }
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
                (
                    Git.run(clone, "config", "--get", "push.default") !in DEFAULTS ||
                        Git.run(clone, "config", "--get-all", "remote.${git.remote ?: defaultRemote(clone)}.push") !=
                        null
                )
        val specs = git.refspecs.ifEmpty { listOfNotNull(Git.run(clone, "symbolic-ref", "-q", "HEAD")) }
        val advertised = PushCheck(project).remotes.advertised(url)
        val updates = specs.map { update(clone, it, advertised) }
        return updates.takeUnless { whole || configured || specs.isEmpty() || null in it }?.filterNotNull()
    }

    private fun update(
        clone: Path,
        spec: String,
        advertised: Map<String, String>
    ): PushCheck.Update? {
        val source = spec.removePrefix("+").substringBefore(':')
        val target = spec.substringAfter(':', "").takeIf { ':' in spec }
        val local =
            source
                .takeUnless { it.isEmpty() || '*' in it }
                ?.let { Git.run(clone, "rev-parse", "-q", "--verify", "$it^{commit}") }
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

    private fun fetch(
        clone: Path,
        commit: String
    ): Boolean =
        Git.run(project, "cat-file", "-e", "$commit^{commit}") != null ||
            Git.run(project, "fetch", "--quiet", "--no-tags", "--no-write-fetch-head", clone.toString(), commit) != null

    private companion object {
        const val ORIGIN = "origin"
        const val ZERO = "0000000000000000000000000000000000000000"
        private val WHOLE = setOf("--all", "--branches", "--tags", "--mirror", "--delete", "-d", "--prune")
        private val DEFAULTS = setOf(null, "simple", "current")
    }
}

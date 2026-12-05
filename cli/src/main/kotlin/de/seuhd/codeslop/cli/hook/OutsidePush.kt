package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.review.PushCheck
import de.seuhd.codeslop.cli.util.Git
import java.nio.file.Files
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
     * The outcome of the push [git] from the clone that holds [directory], or null when it pushes to no remote of the
     * project. [alone] says whether the line runs nothing but the push.
     */
    fun check(
        directory: Path,
        git: GitCommand,
        alone: Boolean
    ): Outcome? {
        val clone = Git.toplevel(directory)
        val url = clone?.let { url(it, git.remote) }
        return if (clone == null || url == null ||
            urls().none { same(it, url) }
        ) {
            null
        } else {
            checked(clone, url, git, alone)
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
                !updates.all { fetch(clone, it.local) } -> "$label has commits that the project cannot fetch"
                else -> null
            }
        if (question != null || updates == null) return Outcome(questions = listOfNotNull(question))
        val result = PushCheck(project).check(updates, url)
        return Outcome(refusals = messages(result).map { "$label: $it" }, notes = result.notes)
    }

    private fun messages(result: CheckResult): List<String> = result.violations.map { it.toString() } + result.failures

    private fun url(
        clone: Path,
        remote: String?
    ): String? {
        val name = remote ?: defaultRemote(clone)
        return if (':' in name || '/' in name) name else Git.run(clone, "remote", "get-url", "--push", name)
    }

    private fun defaultRemote(clone: Path): String {
        val branch = Git.run(clone, "symbolic-ref", "-q", "--short", "HEAD")
        return listOfNotNull(
            branch?.let { Git.run(clone, "config", "--get", "branch.$it.pushRemote") },
            Git.run(clone, "config", "--get", "remote.pushDefault"),
            branch?.let { Git.run(clone, "config", "--get", "branch.$it.remote") }
        ).firstOrNull() ?: ORIGIN
    }

    private fun urls(): List<String> =
        Git
            .run(project, "remote")
            ?.lines()
            ?.filter { it.isNotBlank() }
            ?.flatMap { name ->
                listOf(listOf("--all"), listOf("--push", "--all")).flatMap { args ->
                    Git.run(project, *(listOf("remote", "get-url") + args + name).toTypedArray())?.lines().orEmpty()
                }
            }.orEmpty()

    private fun same(
        first: String,
        second: String
    ): Boolean = normal(first) == normal(second)

    private fun normal(url: String): String {
        val local = runCatching { Path.of(url.removePrefix("file://")) }.getOrNull()?.takeIf { Files.exists(it) }
        val text = local?.toRealPath()?.toString() ?: url
        return text.trimEnd('/').removeSuffix(".git").trimEnd('/')
    }

    private fun updates(
        clone: Path,
        url: String,
        git: GitCommand
    ): List<PushCheck.Update>? {
        val whole = git.options.any { it.substringBefore('=') in WHOLE }
        val specs = git.refspecs.ifEmpty { listOfNotNull(Git.run(clone, "symbolic-ref", "-q", "HEAD")) }
        val advertised = PushCheck(project).remotes.advertised(url)
        val updates = specs.map { update(clone, it, advertised) }
        return updates.takeUnless { whole || specs.isEmpty() || null in it }?.filterNotNull()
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
    }
}

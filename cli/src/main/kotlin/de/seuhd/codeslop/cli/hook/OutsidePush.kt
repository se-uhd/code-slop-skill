package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.review.RemoteCommits
import de.seuhd.codeslop.cli.util.Git
import java.nio.file.Path

/**
 * Finds a push from a clone outside the project to a URL of a project remote (ADR 016). Git runs the hooks of that
 * clone, not the pre-push hook of the project, so the guard gives such a push to the user.
 */
class OutsidePush(
    private val project: Path
) {
    /**
     * The reason to ask about the push [git] from the repository at [directory], a clone with or without a worktree,
     * or null when the push does not go to a project remote.
     */
    fun check(
        directory: Path,
        git: GitCommand
    ): String? {
        val clone = Git.toplevel(directory) ?: Git.run(directory, "rev-parse", "--absolute-git-dir")?.let(Path::of)
        val ours = urls(project, ::projectUrls).toSet()
        val url = clone?.let { from -> pushUrls(from, git.remote).firstOrNull { GitUrls.normal(it, from) in ours } }
        return if (clone == null || url == null) {
            null
        } else {
            val target = RemoteCommits.redacted(GitUrls.absolute(url, clone))
            "the push from the clone $clone to the project remote $target runs outside the project, where Git runs " +
                "the hooks of that clone"
        }
    }

    // ADR-016 the URLs that the push goes to: each push URL of the remote, or the URL in the line after insteadOf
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
            Git.run(project, "remote", "get-url", *args.toTypedArray(), name)?.lines().orEmpty()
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

    private companion object {
        const val ORIGIN = "origin"
    }
}

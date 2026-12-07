package de.seuhd.codeslop.cli.util

import java.nio.file.Path
import java.util.UUID

/**
 * The URLs of the remotes of the configuration of Git, as `git remote -v` gives them after the rules of Git, such as
 * `insteadOf`, `pushInsteadOf`, and an empty value that clears the values before it. Git lists each push URL of a
 * remote but only the first URL that it fetches from, the one that `git fetch` uses. It lists no remote of
 * `.git/remotes/` or `.git/branches/`.
 */
class GitRemotes private constructor(
    private val fetch: Map<String, String>,
    private val push: Map<String, List<String>>
) {
    /** Each URL that Git fetches from or pushes to for a remote of the configuration. */
    val urls: List<String> = (fetch.values + push.values.flatten()).distinct()

    /** The remote whose URL to fetch from is [url], the first in the order of Git, or null without one. */
    fun named(url: String): String? = fetch.entries.firstOrNull { it.value == url }?.key

    private fun pushed(name: String): List<String> = push[name].orEmpty()

    companion object {
        private val LINE = Regex("""^([^\t]*)\t(.*) \((fetch|push)\)(?: \[[^\]]*\])?$""")
        private const val NO_SUCH_REMOTE = 2
        private const val FETCH = "fetch"

        /** The remotes of the repository of [dir], or none when Git fails. */
        fun read(dir: Path): GitRemotes = parse(Git.run(dir, "remote", "-v").orEmpty())

        /**
         * The URLs that `git push <name>` in [dir] pushes to, for a remote or a URL [name], or null when Git fails. A
         * URL gets the rules of Git as the URL of a remote with a random name, and `git remote get-url` gives a remote
         * of `.git/remotes/` or `.git/branches/`.
         */
        fun pushUrls(
            dir: Path,
            name: String
        ): List<String>? {
            val probe = "code-slop-${UUID.randomUUID()}"
            val remotes = Git.run(dir, "-c", "remote.$probe.url=$name", "remote", "-v")?.let(::parse) ?: return null
            val configured = remotes.pushed(name).takeIf { it.isNotEmpty() }
            return configured ?: unconfigured(dir, name) { remotes.pushed(probe) }
        }

        private fun unconfigured(
            dir: Path,
            name: String,
            url: () -> List<String>
        ): List<String>? {
            val file = Git.exec(dir, listOf("remote", "get-url", "--push", "--all", "--", name))
            return when (file?.code) {
                0 -> file.text.lines()
                NO_SUCH_REMOTE -> url()
                else -> null
            }
        }

        private fun parse(text: String): GitRemotes {
            val fetch = linkedMapOf<String, String>()
            val push = linkedMapOf<String, MutableList<String>>()
            text.lines().mapNotNull { LINE.matchEntire(it)?.destructured }.forEach { (name, url, kind) ->
                if (kind == FETCH) fetch.putIfAbsent(name, url) else push.getOrPut(name, ::mutableListOf).add(url)
            }
            return GitRemotes(fetch, push)
        }
    }
}

package de.seuhd.codeslop.cli.hook

import java.nio.file.Files
import java.nio.file.Path

/**
 * The URLs of Git remotes in one form, so that two spellings of the same repository compare equal (ADR 016). A URL of a
 * host counts by the host in lowercase and the path without `.git`, whatever the scheme, the user, and the port, as in
 * `https://`, `ssh://`, and `user@host:path`. A local path, also with `file://`, counts by its real path, resolved
 * against the directory of the push.
 */
object GitUrls {
    private val SCHEME = Regex("""^([a-zA-Z][a-zA-Z0-9+.-]*)://(?:[^@/]*@)?([^/:]+)(?::[0-9]*)?(/.*)?$""")
    private val SCP = Regex("""^(?:[^@/]+@)?([^/:]+):(.*)$""")

    /** The form of [url] for a comparison, with a local path resolved against the directory [base]. */
    fun normal(
        url: String,
        base: Path
    ): String {
        val text = url.trim()
        val scheme = SCHEME.find(text)?.destructured?.takeUnless { (name) -> name.equals("file", ignoreCase = true) }
        val scp =
            SCP.find(text)?.destructured?.takeIf {
                scheme == null && !text.startsWith("/") &&
                    !text.startsWith("file:")
            }
        return when {
            scheme != null -> scheme.let { (_, name, path) -> host(name, path) }
            scp != null -> scp.let { (name, path) -> host(name, path) }
            else -> "file:" + local(text, base).removeSuffix(".git").trimEnd('/')
        }
    }

    /** The URL [url] as Git reaches it from [base], with a local path made absolute for another directory. */
    fun absolute(
        url: String,
        base: Path
    ): String = if (normal(url, base).startsWith("file:")) local(url.trim(), base) else url

    private fun host(
        name: String,
        path: String
    ): String = name.lowercase() + ":" + path.trim('/').removeSuffix(".git").trimEnd('/')

    private fun local(
        url: String,
        base: Path
    ): String {
        val path = url.removePrefix("file://localhost").removePrefix("file://")
        val resolved = runCatching { Posts.resolve(base, path) }.getOrNull() ?: return path
        val existing = listOf(resolved, Path.of("$resolved.git")).firstOrNull { Files.exists(it) }
        val real = existing?.let { runCatching { it.toRealPath() }.getOrNull() } ?: resolved
        return real.toString()
    }
}

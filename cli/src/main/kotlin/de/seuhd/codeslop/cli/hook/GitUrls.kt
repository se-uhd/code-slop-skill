package de.seuhd.codeslop.cli.hook

import java.nio.file.Files
import java.nio.file.Path

/**
 * Normalizes the URLs of Git remotes so that two spellings of the same repository compare equal (ADR 016). A host URL,
 * such as `https://`, `ssh://`, or `user@host:path`, becomes the host and the path without `.git`, whatever the scheme,
 * user, and port. A local path, also with `file://`, becomes its real path, resolved against the directory of the push.
 * The result is lowercase, since a host or a file system may ignore case.
 */
object GitUrls {
    private val SCHEME = Regex("""^([a-zA-Z][a-zA-Z0-9+.-]*)://(?:[^@/]*@)?([^/:]+)(?::[0-9]*)?(/.*)?$""")
    private val SCP = Regex("""^(?:[^@/]+@)?([^/:]+):(.*)$""")

    /** Returns the normal form of [url] for comparison, with a local path resolved against [base]. */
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
        val form =
            when {
                scheme != null -> scheme.let { (_, name, path) -> host(name, path) }
                scp != null -> scp.let { (name, path) -> host(name, path) }
                else -> "file:" + local(text, base).removeSuffix(".git").trimEnd('/')
            }
        return form.lowercase()
    }

    /** Returns [url] with a local path made absolute against [base], so that Git reaches it from another directory. */
    fun absolute(
        url: String,
        base: Path
    ): String = if (normal(url, base).startsWith("file:")) local(url.trim(), base) else url

    private fun host(
        name: String,
        path: String
    ): String = name + ":" + path.trim('/').removeSuffix(".git").trimEnd('/')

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

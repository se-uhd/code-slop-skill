package de.seuhd.codeslop.cli.config

import de.seuhd.codeslop.cli.util.Git
import de.seuhd.codeslop.cli.util.RepositoryPaths
import de.seuhd.codeslop.cli.util.UnsafePathException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.invariantSeparatorsPathString

/**
 * The configuration of a repository, read from the first of [FILE_NAMES] that exists in its root. Each check reads its
 * own table, such as `[tests]` for the test scanner, and gets its defaults when the table or the file is missing. A key
 * is a dotted path, such as `tests.baseline`.
 */
class Config(
    val values: Map<String, Any?>,
    /** The file that the configuration comes from, or null for the defaults. */
    val source: Path? = null
) {
    fun value(path: String): Any? =
        path.split('.').fold(values as Any?) { current, part ->
            (current as? Map<*, *>)?.get(part)
        }

    fun string(path: String): String? = value(path) as? String

    fun int(path: String): Int? = (value(path) as? Long)?.toInt()

    fun bool(path: String): Boolean? = value(path) as? Boolean

    fun strings(path: String): List<String>? = (value(path) as? List<*>)?.map { it.toString() }

    /** The table at [path] as a configuration of its own, or an empty one. */
    @Suppress("UNCHECKED_CAST")
    fun table(path: String): Config = Config((value(path) as? Map<String, Any?>).orEmpty(), source)

    /** The entries of the array of tables at [path]. */
    @Suppress("UNCHECKED_CAST")
    fun tables(path: String): List<Config> =
        (value(path) as? List<*>)
            ?.filterIsInstance<Map<*, *>>()
            ?.map { Config(it as Map<String, Any?>, source) }
            .orEmpty()

    companion object {
        /** The places of the configuration file, relative to the root of the repository, in the order of lookup. */
        val FILE_NAMES =
            listOf("code-slop.toml", ".code-slop.toml", "config/code-slop.toml", ".claude/code-slop/code-slop.toml")

        val EMPTY = Config(emptyMap())

        /**
         * Reads the configuration of the repository at [root], or returns [EMPTY] when it has none. Throws
         * [UnsafePathException] when the file is a symbolic link that leads out of the repository.
         */
        fun load(root: Path): Config {
            val name = FILE_NAMES.firstOrNull { Files.isRegularFile(root.resolve(it)) } ?: return EMPTY
            val file = RepositoryPaths.resolve(root, name, "The configuration file")
            return Config(Toml.parse(Files.readString(file)), file)
        }

        /**
         * Reads the configuration that the commit [revision] of the worktree [root] holds, HEAD by default, or returns
         * [EMPTY] without one, without a commit, or for invalid TOML. The hook reads it, so that an uncommitted change
         * of the configuration cannot turn off a check. A committed link is followed only to a file of the same commit.
         */
        fun committed(
            root: Path,
            revision: String = "HEAD"
        ): Config = committedFile(root, revision)?.let { (name, text) -> parse(root, name, text) } ?: EMPTY

        /**
         * The name and the text of the configuration file that the commit [revision] of the worktree [root] holds, as
         * [committed] reads it, or null without one.
         */
        fun committedFile(
            root: Path,
            revision: String = "HEAD"
        ): Pair<String, String>? {
            val name = FILE_NAMES.firstOrNull { Git.run(root, "cat-file", "-e", "$revision:$it") != null }
            val text = name?.let { committedPath(root, it, revision) }?.let { Git.run(root, "show", "$revision:$it") }
            return if (name != null && text != null) name to text else null
        }

        /** The configuration of the TOML [text] of the file [name] in [root], or [EMPTY] for invalid TOML. */
        fun parse(
            root: Path,
            name: String,
            text: String
        ): Config = runCatching { Config(Toml.parse(text), root.resolve(name)) }.getOrNull() ?: EMPTY

        /**
         * The configuration file of the worktree [root] that differs from the commit [revision], HEAD by default, read
         * without following a link.
         */
        fun uncommitted(
            root: Path,
            revision: String = "HEAD"
        ): String? =
            FILE_NAMES.firstOrNull { name ->
                val file = root.resolve(name)
                val working =
                    when {
                        Files.isSymbolicLink(file) -> Files.readSymbolicLink(file).toString()
                        Files.isRegularFile(file) -> String(Files.readAllBytes(file)).trimEnd('\n')
                        else -> null
                    }
                working != Git.run(root, "show", "$revision:$name")
            }

        private fun committedPath(
            root: Path,
            name: String,
            revision: String
        ): String? {
            val link = Git.run(root, "ls-tree", revision, "--", name)?.substringBefore(' ') == LINK
            return if (link) Git.run(root, "show", "$revision:$name")?.let { linked(name, it) } else name
        }

        private fun linked(
            name: String,
            target: String
        ): String? {
            val resolved =
                Path
                    .of(name)
                    .resolveSibling(target)
                    .normalize()
                    .invariantSeparatorsPathString
            return resolved.takeUnless { Path.of(target).isAbsolute || it.startsWith("..") }
        }

        private const val LINK = "120000"
    }
}

package de.seuhd.codeslop.cli.config

import de.seuhd.codeslop.cli.util.Git
import java.nio.file.Files
import java.nio.file.Path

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

        /** Reads the configuration of the repository at [root], or returns [EMPTY] when it has none. */
        fun load(root: Path): Config {
            val file = FILE_NAMES.map { root.resolve(it) }.firstOrNull { Files.isRegularFile(it) } ?: return EMPTY
            return Config(Toml.parse(Files.readString(file)), file)
        }

        /**
         * Reads the configuration that HEAD of the worktree [root] holds, or returns [EMPTY] without one, without a
         * commit, or when it is no valid TOML. The hook reads it, so that an uncommitted change cannot turn it off.
         */
        fun committed(root: Path): Config {
            val (name, text) =
                FILE_NAMES.firstNotNullOfOrNull { name -> Git.run(root, "show", "HEAD:$name")?.let { name to it } }
                    ?: return EMPTY
            return runCatching { Config(Toml.parse(text), root.resolve(name)) }.getOrDefault(EMPTY)
        }

        /** The configuration file of the worktree [root] that differs from the one of HEAD, or null. */
        fun uncommitted(root: Path): String? =
            FILE_NAMES.firstOrNull { name ->
                val file = root.resolve(name)
                val working = if (Files.isRegularFile(file)) String(Files.readAllBytes(file)).trimEnd('\n') else null
                working != Git.run(root, "show", "HEAD:$name")
            }
    }
}

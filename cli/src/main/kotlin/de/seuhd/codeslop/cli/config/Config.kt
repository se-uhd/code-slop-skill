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
 * is a dotted path, such as `tests.baseline`. A getter of a type throws a [ConfigException] that names the key when the
 * value has another type, so that a value of the wrong type cannot turn a setting off.
 */
class Config(
    val values: Map<String, Any?>,
    /** The file that the configuration comes from, or null for the defaults. */
    val source: Path? = null,
    private val tablePath: String = "",
    private val lenient: Boolean = false
) {
    /**
     * This configuration as the getters read it before they checked the types: A value of another type is absent, and
     * an array of strings takes the text of each value. The comparison with a base revision reads the base this way.
     */
    fun lenient(): Config = Config(values, source, tablePath, lenient = true)

    /** The value at [path], of any type, or null without one. Throws [ConfigException] when a part is no table. */
    fun value(path: String): Any? {
        val parts = path.split('.')
        return parts.indices.fold<Int, Any?>(values) { current, index ->
            when (current) {
                null -> null
                is Map<*, *> -> current[parts[index]]
                else -> refuse(parts.take(index).joinToString("."), current, TABLE)
            }
        }
    }

    fun string(path: String): String? = typed(path, "string")

    fun int(path: String): Int? = typed<Long>(path, "integer")?.toInt()

    fun bool(path: String): Boolean? = typed(path, "boolean")

    fun strings(path: String): List<String>? =
        typed<List<*>>(path, "array of strings")?.map {
            it as? String ?: refuse(path, it, "string", "holds") ?: it.toString()
        }

    /** The table at [path] as a configuration of its own, or an empty one. */
    @Suppress("UNCHECKED_CAST")
    fun table(path: String): Config =
        Config((typed<Map<*, *>>(path, TABLE) as Map<String, Any?>?).orEmpty(), source, key(path), lenient)

    /** The entries of the array of tables at [path]. */
    @Suppress("UNCHECKED_CAST")
    fun tables(path: String): List<Config> =
        typed<List<*>>(path, "array of tables").orEmpty().mapNotNull { entry ->
            (entry as? Map<String, Any?> ?: refuse(path, entry, TABLE, "holds"))?.let {
                Config(it, source, key(path), lenient)
            }
        }

    private inline fun <reified T> typed(
        path: String,
        type: String
    ): T? = value(path)?.let { it as? T ?: refuse(path, it, type) }

    private fun key(path: String): String = listOf(tablePath, path).filter { it.isNotEmpty() }.joinToString(".")

    private fun refuse(
        path: String,
        value: Any?,
        type: String,
        verb: String = "is"
    ): Nothing? {
        if (lenient) return null
        val key = key(path)
        val table = key.substringBeforeLast('.', "")
        val name = if (table.isEmpty()) key else "[$table] ${key.substringAfterLast('.')}"
        val shown =
            when (value) {
                is String -> "\"$value\""
                is List<*> -> "an array"
                is Map<*, *> -> "a table"
                else -> value.toString()
            }
        throw ConfigException("$name $verb $shown, which is no $type.")
    }

    companion object {
        /** The possible paths of the configuration file, relative to the root of the repository, in lookup order. */
        val FILE_NAMES =
            listOf("code-slop.toml", ".code-slop.toml", "config/code-slop.toml", ".claude/code-slop/code-slop.toml")

        val EMPTY = Config(emptyMap())

        /**
         * The configuration of a commit whose file Git cannot read without a fetch, such as a blob that a partial clone
         * lacks. Its values are empty, and the hooks count it as one that requires review records (ADR 016).
         */
        val UNREADABLE = Config(emptyMap())

        /** The configuration of a file that is not TOML. Its values are empty, as for a missing file. */
        val INVALID = Config(emptyMap())

        /**
         * Reads the configuration of the repository at [root], or returns [EMPTY] when it has none. Throws
         * [UnsafePathException] when the file is a symbolic link that leads out of the repository, and
         * [ConfigException] when the repository has more than one of [FILE_NAMES].
         */
        fun load(root: Path): Config {
            val names = files(root)
            if (names.size > 1) throw ConfigException(conflict(names))
            val name = names.firstOrNull() ?: return EMPTY
            val file = RepositoryPaths.resolve(root, name, "The configuration file")
            return Config(Toml.parse(Files.readString(file)), file)
        }

        /** The configuration files of the worktree [root] in the order of [FILE_NAMES], of which one is allowed. */
        fun files(root: Path): List<String> = FILE_NAMES.filter { Files.isRegularFile(root.resolve(it)) }

        /** Why a repository with the configuration files [names] has no configuration that a command can use. */
        fun conflict(names: List<String>): String =
            "The repository has ${names.size} code-slop configuration files, ${names.joinToString(" and ")}, " +
                "but only one is allowed. Keep the one that holds the configuration, and delete the others."

        /**
         * The first of [committedFiles] at [revision], HEAD by default, [EMPTY] without one, or [UNREADABLE], with each
         * Git call through [git]. The hook reads it so that an uncommitted change of the configuration cannot turn off
         * a check. The `change-weakens-test` check compares with each file.
         */
        fun committed(
            root: Path,
            revision: String = "HEAD",
            git: (List<String>) -> Git.Output? = { Git.exec(root, it) }
        ): Config {
            val files = committedTexts(root, revision, git, count = 1)
            return if (files == null) UNREADABLE else files.firstOrNull()?.let { parse(root, it) } ?: EMPTY
        }

        /**
         * The configuration of each of [FILE_NAMES] that the commit [revision] of the worktree [root] holds, or [EMPTY]
         * for invalid TOML. A committed link is followed only to a file of the same commit.
         */
        fun committedFiles(
            root: Path,
            revision: String
        ): List<Config> = committedTexts(root, revision).orEmpty().map { parse(root, it) }

        /**
         * The name and the text of the first [count] of [FILE_NAMES] that the commit [revision] of [root] holds, with
         * each Git call through [git]. A link has the text of its target in the commit, or none when it leads out. A
         * revision for which `rev-parse` exits with 1 holds no file, and any other failure of [git] gives null.
         */
        fun committedTexts(
            root: Path,
            revision: String,
            git: (List<String>) -> Git.Output? = { Git.exec(root, it) },
            count: Int = FILE_NAMES.size
        ): List<Pair<String, String?>>? {
            val text = { args: List<String> -> git(args)?.takeIf { it.code == 0 }?.text }
            val verified = git(listOf("rev-parse", "-q", "--verify", "$revision^{commit}"))
            val commit = verified?.takeIf { it.code == 0 }?.text
            val entries =
                commit
                    ?.let { text(listOf("ls-tree", "-z", "--full-tree", it, "--") + FILE_NAMES) }
                    ?.split('\u0000')
                    ?.filter { '\t' in it }
                    ?.associate { it.substringAfter('\t') to it.substringBefore('\t') }
            val files =
                if (commit == null || entries == null) {
                    null
                } else {
                    FILE_NAMES.filter { it in entries }.take(count).map { blob(commit, it, entries.getValue(it), text) }
                }
            return when {
                verified?.code == NO_COMMIT -> emptyList()
                files == null || null in files -> null
                else -> files.filterNotNull()
            }
        }

        /** The configuration of the TOML [text] of the file [name] in [root], or [INVALID] for invalid TOML. */
        fun parse(
            root: Path,
            name: String,
            text: String
        ): Config = runCatching { Config(Toml.parse(text), root.resolve(name)) }.getOrNull() ?: INVALID

        private fun parse(
            root: Path,
            file: Pair<String, String?>
        ): Config = file.second?.let { parse(root, file.first, it) } ?: EMPTY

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

        // ADR-016 the name and the text of the file [name] with the ls-tree [entry] in [commit], or null when Git
        // cannot read it, which the hooks count as a file that requires review records. A link is followed only to a
        // file of the same commit
        private fun blob(
            commit: String,
            name: String,
            entry: String,
            git: (List<String>) -> String?
        ): Pair<String, String?>? {
            val (mode, _, objectName) = entry.split(' ')
            val text = git(listOf("cat-file", "-p", objectName))
            val target =
                text?.takeIf { mode == LINK }?.let { linked(name, it) }?.let {
                    git(listOf("rev-parse", "-q", "--verify", "$commit:$it"))
                }
            return when {
                text == null -> null
                mode != LINK -> name to text
                target == null -> name to null
                else -> git(listOf("cat-file", "-p", target))?.let { name to it }
            }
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
        private const val TABLE = "table"
        private const val NO_COMMIT = 1
    }
}

/** A configuration that no command can use, such as one in two files of a repository or a value of the wrong type. */
class ConfigException(
    message: String
) : IllegalStateException(message)

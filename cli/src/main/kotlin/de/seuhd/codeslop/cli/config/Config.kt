package de.seuhd.codeslop.cli.config

import de.seuhd.codeslop.cli.util.Git
import de.seuhd.codeslop.cli.util.RepositoryPaths
import de.seuhd.codeslop.cli.util.UnsafePathException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.invariantSeparatorsPathString

/**
 * The configuration of a repository, read from the first of [FILE_NAMES] that exists in its root. Each check reads its
 * own table, such as `[tests]` for `scan-tests`, and gets its defaults when the table or the file is missing. A key
 * is a dotted path, such as `tests.baseline`. A getter of a type throws a [ConfigException] that names the key when the
 * value has another type, so that a value of the wrong type cannot turn a setting off. A configuration file of the
 * worktree with a key that no reader takes fails ([ConfigKeys]), and the configuration of a commit is read as it is.
 */
class Config(
    val values: Map<String, Any?>,
    /** The file that the configuration comes from, or null for the defaults. */
    val source: Path? = null,
    private val tablePath: String = "",
    private val lenient: Boolean = false,
    /** The name of [source] in a message, such as `config/code-slop.toml`, or null for the defaults. */
    val name: String? = null
) {
    /**
     * This configuration as the getters read it before they checked the types: A value of another type is absent, and
     * an array of strings takes the text of each value. The comparison with a base revision reads the base this way.
     */
    fun lenient(): Config = Config(values, source, tablePath, lenient = true, name = name)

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
        Config((typed<Map<*, *>>(path, TABLE) as Map<String, Any?>?).orEmpty(), source, key(path), lenient, name)

    /**
     * The entries of the array of tables at [path]. With [plain], an entry may also be a string, which counts as a
     * table with the string at the key [plain], such as a glob of `[tests] exclude` at `path`.
     */
    @Suppress("UNCHECKED_CAST")
    fun tables(
        path: String,
        plain: String? = null
    ): List<Config> {
        val type = if (plain == null) TABLE else "string or $TABLE"
        val array = if (plain == null) "array of ${TABLE}s" else "array of strings or ${TABLE}s"
        return typed<List<*>>(path, array).orEmpty().mapNotNull { entry ->
            val string = plain?.let { key -> (entry as? String)?.let { mapOf(key to it) } }
            val table = entry as? Map<String, Any?> ?: string
            (table ?: refuse(path, entry, type, "holds"))?.let { Config(it, source, key(path), lenient, name) }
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
        val FILE_NAMES = listOf("code-slop.toml", ".code-slop.toml", "config/code-slop.toml")

        val EMPTY = Config(emptyMap())

        /**
         * The configuration of a damaged HEAD, or of a commit whose file Git cannot read without a fetch, such as a
         * blob that a partial clone lacks. Its values are empty, and the hooks count it as one that requires review
         * records (ADR 009).
         */
        val UNREADABLE = Config(emptyMap())

        /** The configuration of a file that is not TOML. Its values are empty, as for a missing file. */
        val INVALID = Config(emptyMap())

        /**
         * Reads the configuration of the repository at [root] ([read]), or [EMPTY] without one. Throws
         * [UnsafePathException] when the file is a symbolic link that leads out of the repository, and
         * [ConfigException] when the repository has more than one of [FILE_NAMES].
         */
        fun load(root: Path): Config {
            val names = files(root)
            if (names.size > 1) throw ConfigException(conflict(names), "several-configuration-files")
            val name = names.firstOrNull() ?: return EMPTY
            return read(RepositoryPaths.resolve(root, name, "The configuration file"), name)
        }

        /**
         * The configuration in [file], which a message names as [name]. Throws [ConfigException] for each key that no
         * command and no skill reads ([ConfigKeys]), and [Toml.TomlException] for a file that is not TOML.
         */
        fun read(
            file: Path,
            name: String
        ): Config {
            val values = Toml.parse(Files.readString(file))
            val unknown = ConfigKeys.problems(values, name)
            if (unknown.isNotEmpty()) throw ConfigException(unknown.joinToString(" "), "unknown-setting")
            return Config(values, file, name = name)
        }

        /**
         * The configuration files of the worktree [root] among [FILE_NAMES], in their order, of which one is allowed.
         */
        fun files(root: Path): List<String> = FILE_NAMES.filter { Files.isRegularFile(root.resolve(it)) }

        /** Why a repository with the configuration files [names] has no configuration that a command can use. */
        fun conflict(names: List<String>): String =
            "The repository has ${names.size} code-slop configuration files, ${names.joinToString(" and ")}, " +
                "but only one is allowed. Keep the one that holds the configuration, and delete the others."

        /**
         * The first of [committedFiles] at [revision], HEAD by default, [EMPTY] without one, or [UNREADABLE], with each
         * Git call through [git]. The hook reads it so that an uncommitted change of the configuration cannot turn off
         * a check.
         */
        fun committed(
            root: Path,
            revision: String = "HEAD",
            git: (List<String>) -> Git.Output? = { Git.exec(root, it) }
        ): Config {
            val files = committedTexts(root, revision, git, count = 1) ?: return UNREADABLE
            return files.firstOrNull()?.let { [name, text] -> parse(root, name, text) } ?: EMPTY
        }

        /**
         * The configuration of each of [FILE_NAMES] that the commit [revision] of [root] holds,
         * or [EMPTY] for invalid TOML, with which `workaround` compares. A link leads only to a file of the commit.
         */
        fun committedFiles(
            root: Path,
            revision: String
        ): List<Config> = committedTexts(root, revision).orEmpty().map { [name, text] -> parse(root, name, text) }

        /**
         * The name and the text of the first [count] of [FILE_NAMES] in [revision] of [root], with each Git call by
         * [git]. A link has the text of its target there, or none when it leads out. An unknown revision and a HEAD
         * without a commit hold no file. A damaged HEAD and any other failure of [git] give null.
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
                    FILE_NAMES.filter { it in entries }.take(count).map { blob(commit, it, entries.getValue(it), git) }
                }
            return when {
                verified?.code == NO_COMMIT && (revision != "HEAD" || Git.unborn(root)) -> emptyList()
                files == null || null in files -> null
                else -> files.filterNotNull()
            }
        }

        /**
         * The configuration of the TOML [text] of the file [name] of a commit in [root], [EMPTY] without a text, such
         * as for a link that leads out of the commit, or [INVALID] for a text that is not TOML.
         */
        fun parse(
            root: Path,
            name: String,
            text: String?
        ): Config {
            val values = text?.let { runCatching { Toml.parse(it) }.getOrNull() }
            return values?.let { Config(it, root.resolve(name), name = name) }
                ?: if (text == null) EMPTY else INVALID
        }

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

        // ADR-009 the name and the text of the file [name] with the ls-tree [entry] in [commit], or null when Git
        // cannot read it, which the hooks count as a file that requires review records. A link is followed only to a
        // file of the same commit
        private fun blob(
            commit: String,
            name: String,
            entry: String,
            git: (List<String>) -> Git.Output?
        ): Pair<String, String?>? {
            val output = { args: List<String> -> git(args)?.takeIf { it.code == 0 } }
            val content = { id: String -> output(listOf("cat-file", "-p", id))?.content }
            val [mode, _, objectName] = entry.split(' ')
            val text = content(objectName)
            val target =
                text?.takeIf { mode == LINK }?.let { linked(name, it) }?.let {
                    output(listOf("rev-parse", "-q", "--verify", "$commit:$it"))?.text
                }
            return when {
                text == null -> null
                mode != LINK -> name to text
                target == null -> name to null
                else -> content(target)?.let { name to it }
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

/**
 * A configuration that no command can use, such as one in two files of a repository or a value of the wrong type, with
 * the [kind] of its row, such as `invalid-setting`.
 */
class ConfigException(
    override val message: String,
    val kind: String = INVALID_SETTING
) : IllegalStateException(message) {
    companion object {
        /** The kind of a value of the wrong type, or of a value that a table refuses. */
        const val INVALID_SETTING = "invalid-setting"
    }
}

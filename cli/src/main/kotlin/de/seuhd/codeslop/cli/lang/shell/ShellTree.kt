package de.seuhd.codeslop.cli.lang.shell

import de.seuhd.codeslop.cli.json.Json
import de.seuhd.codeslop.cli.lang.SourceFile

/**
 * The syntax tree of a shell file, read once from the JSON that shfmt prints ([Shfmt]). Without a tree, [failure] and
 * its [cause] say why, and the tree has no statements. [statements] and [commands] list every statement and every
 * simple command, test, arithmetic command, and declaration in the order of the code, also inside command
 * substitutions. [bodies] lists the functions and the Bats tests.
 */
class ShellTree private constructor(
    file: SourceFile,
    val failure: String?,
    val cause: Shfmt.Cause?,
    root: Map<*, *>?
) {
    val statements: List<ShellStatement>
    val commands: List<ShellCommand>
    val bodies: List<ShellBody>

    /** The statements of the file itself, outside every compound and function. */
    val top: List<ShellStatement>

    /** Each command substitution with its first command, such as `date` in `$(date +%s)`. */
    val substitutions: List<Pair<ShellNode, ShellCommand?>>

    init {
        val walker = Walker(file)
        top = root?.let { walker.list(ShellNode(it, Offsets.of(file.text)).nodes("Stmts"), Place()) }.orEmpty()
        statements = walker.statements
        commands = walker.commands.sortedBy { it.start }
        bodies = walker.bodies.sortedBy { it.start }
        substitutions = walker.substitutions
    }

    private val owned by lazy { commands.groupBy { it.statement.owner } }
    private val ownedStatements by lazy { statements.groupBy { it.owner } }
    private val starts by lazy { IntArray(commands.size) { commands[it].start } }

    /** The commands in the body of [owner], a function or a Bats test, without those of a function that it declares. */
    fun commands(owner: ShellNode?): List<ShellCommand> = owned[owner].orEmpty()

    /** The statements in the body of [owner], as in [commands]. */
    fun statements(owner: ShellNode?): List<ShellStatement> = ownedStatements[owner].orEmpty()

    /** The commands that start at or after [start] and before [end], found by binary search. */
    fun commands(
        start: Int,
        end: Int
    ): List<ShellCommand> {
        var low = 0
        var high = starts.size
        while (low < high) {
            val middle = (low + high) ushr 1
            if (starts[middle] < start) low = middle + 1 else high = middle
        }
        return commands.subList(low, commands.size).takeWhile { it.start < end }
    }

    /** The Bats tests: each `@test`, and each function whose line ends with `{ # @test`. */
    val tests: List<ShellBody> get() = bodies.filter { it.test }

    /** The functions that are not Bats tests. */
    val functions: List<ShellBody> get() = bodies.filter { !it.test }

    companion object {
        /** The tree of [file] from the shfmt at [executable]. */
        fun of(
            file: SourceFile,
            executable: String = Shfmt.EXECUTABLE
        ): ShellTree =
            try {
                val output = Shfmt.read(file.path, file.text, executable)
                val root = output.json?.let(::parse)
                val failure = output.failure ?: "shfmt printed no syntax tree".takeIf { root == null }
                val cause = output.cause ?: Shfmt.Cause.FAILED.takeIf { root == null }
                ShellTree(file, failure, cause, root)
            } catch (e: OutOfMemoryError) {
                throw IllegalStateException("the memory does not hold the syntax tree of ${file.path}", e)
            }

        private fun parse(json: String): Map<*, *>? =
            try {
                Json.parse(json) as? Map<*, *>
            } catch (_: Json.JsonException) {
                null
            }
    }
}

/**
 * A node of the JSON tree of shfmt, such as a statement, a command, or a word. [type] is the type that shfmt names,
 * such as `CallExpr`, or null for a node whose field fixes its type, such as a statement or the word of an argument.
 */
class ShellNode internal constructor(
    private val map: Map<*, *>,
    private val offsets: Offsets
) {
    val type: String? get() = map["Type"] as? String
    val start: Int get() = offsets.of(map["Pos"])
    val end: Int get() = offsets.of(map["End"])

    fun node(key: String): ShellNode? = (map[key] as? Map<*, *>)?.let { ShellNode(it, offsets) }

    fun nodes(key: String): List<ShellNode> =
        (map[key] as? List<*>).orEmpty().filterIsInstance<Map<*, *>>().map { ShellNode(it, offsets) }

    fun flag(key: String): Boolean = map[key] == true

    fun string(key: String): String? = map[key] as? String

    /** The offset of the position in the field [key], such as `OpPos`, or -1. */
    fun offset(key: String): Int = map[key]?.let(offsets::of) ?: -1

    /** The child nodes in their order, such as the parts of a word, without the positions and the comments. */
    val children: List<ShellNode>
        get() =
            map.entries
                .asSequence()
                .filter { it.key != "Comments" }
                .flatMap { [_, value] -> value as? List<*> ?: listOf(value) }
                .filterIsInstance<Map<*, *>>()
                .filter { "Offset" !in it }
                .map { ShellNode(it, offsets) }
                .toList()
}

internal class Offsets private constructor(
    private val chars: IntArray
) {
    fun of(position: Any?): Int {
        val bytes = ((position as? Map<*, *>)?.get("Offset") as? Long)?.toInt() ?: return -1
        return chars.getOrElse(bytes) { chars.last() }
    }

    companion object {
        fun of(text: String): Offsets {
            val chars = IntArray(text.toByteArray().size + 1)
            var bytes = 0
            var index = 0
            while (index < text.length) {
                val end = index + Character.charCount(text.codePointAt(index))
                val length = text.substring(index, end).toByteArray().size
                repeat(length) { chars[bytes + it] = index }
                bytes += length
                index = end
            }
            chars[bytes] = text.length
            return Offsets(chars)
        }
    }
}

package de.seuhd.codeslop.cli.hook

import java.nio.file.Files
import java.nio.file.Path

// ADR-016 the one table of the commands that write, replace, or remove the files that their operands name, with the
// operands that each writes. ShellFiles and GuardedPaths take their sets from it. A copy
// writes its last operand with the text of its one source. A copy into a directory, given by -t or as the last
// operand, writes the file of the name of each source there, with the text of that source. A copy of the entries of
// a directory writes the file of the name of each entry there. A move writes as a copy does and removes its sources.
// tee writes each operand with its standard input, and dd writes the file of of= with the text of if= or of its
// standard input. A link writes its last operand, and an in-place edit each operand after its script, both with a text
// that the parser does not read. A truncation writes each operand with such a text, and a removal writes no text. A
// move and a removal also remove a directory with all that it holds
internal object FileWriters {
    /**
     * A [file] that a command writes. [source] names the file that gives its text, `-` for the standard input, or null
     * for a text that the parser does not read. [partial] is true when the command appends to the file or keeps a part
     * of it.
     */
    data class Write(
        val file: String,
        val source: String?,
        val partial: Boolean = false
    )

    private enum class Form { COPY, MOVE, DD, TEE, LINK, IN_PLACE, REMOVAL, TRUNCATION }

    private val TABLE: Map<String, Form> =
        listOf("cp", "install", "rsync", "ditto").associateWith { Form.COPY } +
            mapOf("mv" to Form.MOVE, "dd" to Form.DD, "tee" to Form.TEE, "ln" to Form.LINK) +
            listOf("sed", "gsed", "perl", "ruby").associateWith { Form.IN_PLACE } +
            listOf("rm", "rmdir", "unlink", "shred").associateWith { Form.REMOVAL } +
            mapOf("truncate" to Form.TRUNCATION)

    /** Whether [command] writes, replaces, or removes the files that its operands name. */
    fun changesOperands(command: ShellLine.Command): Boolean = form(command.name, command.arguments) != null

    /** The operands that [command] removes with all that they hold: each of a removal, and the sources of a move. */
    fun removed(command: ShellLine.Command): List<String> =
        when (form(command.name, command.arguments)) {
            Form.REMOVAL -> command.arguments.filter { !it.startsWith("-") }
            Form.MOVE -> written(listOf(command.name) + command.arguments) { true }.mapNotNull { it.source }
            else -> emptyList()
        }

    /**
     * The files that the command [words], its name followed by its arguments, writes with a text. [entries] returns the
     * names in an operand that is a directory, and [directory] returns true for an operand that is a directory that
     * exists.
     */
    fun written(
        words: List<String>,
        entries: (String) -> List<String> = { emptyList() },
        directory: (String) -> Boolean = { false }
    ): List<Write> {
        val arguments = words.drop(1)
        val name = words.firstOrNull()?.substringAfterLast('/').orEmpty()
        val options = if (name in TARGETS) CopyOptions(arguments) else null
        val operands =
            arguments
                .filterIndexed { index, word -> !word.startsWith("-") && options?.values?.contains(index) != true }
                .filter { it.isNotEmpty() }
        val appends = arguments.any { it == "-a" || it == "--append" }
        return when (form(name, arguments)) {
            Form.COPY -> copies(operands, options, directory) + contents(name, operands, options, entries)
            Form.MOVE -> copies(operands, options, directory)
            Form.DD -> dd(operands)
            Form.TEE -> operands.map { Write(it, STDIN, partial = appends) }
            Form.LINK -> listOfNotNull(operands.lastOrNull()?.let { Write(it, null) })
            Form.IN_PLACE -> operands.drop(1).map { Write(it, null) }
            Form.TRUNCATION -> operands.map { Write(it, null, partial = true) }
            Form.REMOVAL, null -> emptyList()
        }
    }

    // ADR-016 the form of the command name, where an in-place edit writes only with an in-place option
    private fun form(
        name: String,
        arguments: List<String>
    ): Form? =
        TABLE[name]?.takeIf { form ->
            form != Form.IN_PLACE || arguments.any { IN_PLACE_OPTION.containsMatchIn(it) }
        }

    // ADR-016 a copy into a directory, by -t or by a last operand of several that ends in / or is a directory, writes
    // the file of the name of each source in that directory. With -T, the last operand is the target file
    private fun copies(
        operands: List<String>,
        options: CopyOptions?,
        directory: (String) -> Boolean
    ): List<Write> {
        val last = operands.lastOrNull()
        val lastMayBeDirectory = operands.size > 1 && options?.plain != true
        val into = options?.directory ?: last?.takeIf { lastMayBeDirectory && (it.endsWith("/") || directory(it)) }
        val sources = if (options?.directory != null) operands else operands.dropLast(1)
        return if (into == null) {
            listOfNotNull(last?.let { Write(it, sources.singleOrNull()) })
        } else {
            sources.mapNotNull { source ->
                source.trimEnd('/').substringAfterLast('/').takeIf { it !in NO_NAMES }?.let {
                    Write(into.trimEnd('/') + "/" + it, source)
                }
            }
        }
    }

    // ADR-016 a copy of the entries of a directory writes the file of the name of each entry in the destination, the
    // value of -t or the last of several operands. cp copies the entries of a source that ends in /., rsync of one that
    // ends in /, and ditto of a directory. cp of a source that ends in / copies the entries on macOS and the directory
    // with GNU cp, so these files get a text that the parser does not read
    private fun contents(
        name: String,
        operands: List<String>,
        options: CopyOptions?,
        entries: (String) -> List<String>
    ): List<Write> {
        val last = operands.lastOrNull()?.takeIf { operands.size > 1 && options?.plain != true }
        val into = (options?.directory ?: last)?.trimEnd('/')?.takeIf { name in TREES } ?: return emptyList()
        val sources = if (options?.directory != null) operands else operands.dropLast(1)
        return sources.flatMap { source ->
            val whole = source == "." || source.endsWith("/.") || (name == "rsync" && source.endsWith("/"))
            val either = name == "cp" && source.endsWith("/")
            val names = if (whole || either || name == "ditto") entries(source) else emptyList()
            names.map { Write("$into/$it", source.trimEnd('/') + "/" + it, partial = either) }
        }
    }

    /** The names of the entries of the directory [path]: none for a file, null where it is missing or unreadable. */
    fun entries(path: Path?): List<String>? {
        val file = path?.let(Files::exists) == true
        val directory = path?.takeIf(Files::isDirectory) ?: return emptyList<String>().takeIf { file }
        return runCatching {
            Files.list(directory).use { list -> list.limit(MAX_ENTRIES).map { it.fileName.toString() }.toList() }
        }.getOrNull()
    }

    // ADR-016 dd writes the file of of= with the text of if= or of its standard input. conv=notrunc keeps the rest of
    // the file, and oflag=append appends
    private fun dd(operands: List<String>): List<Write> {
        val target = operands.lastOrNull { it.startsWith("of=") }?.removePrefix("of=")
        val source = operands.lastOrNull { it.startsWith("if=") }?.removePrefix("if=") ?: STDIN
        return listOfNotNull(target?.let { Write(it, source, partial = operands.any(PARTIAL::containsMatchIn)) })
    }

    private const val STDIN = "-"
    private val IN_PLACE_OPTION = Regex("""^(-[a-hj-zA-HJ-Z]*i|--in-place)""")
    private val PARTIAL = Regex("""^(conv=.*notrunc|oflag=.*append)""")
    private val NO_NAMES = setOf("", ".", "..")
    private const val MAX_ENTRIES = 10_000L

    // ADR-016 the copies that can copy the entries of a directory, which install cannot
    private val TREES = setOf("cp", "rsync", "ditto")

    // ADR-016 the commands with -t for the target directory. With rsync, -t keeps the modification times
    private val TARGETS = setOf("cp", "mv", "install")
}

// ADR-016 the one table of the readers, for GuardedPaths, PushGuard, and the parser. A reader is a command that reads
// its operands or names no file, so that the checks skip its operands. It can write only through an output option or
// operand, such as sort -o, tree -o, and the second operand of uniq and xxd, or through a program of sed or awk. It
// can also run a program, such as rg --pre or man -P, and the checks read no such program, as the threat model lists.
// sed and awk count without an in-place option
internal object FileReaders {
    /** Whether the command [name] with its [arguments] is a reader, as cat, grep, cd, and `sed -n` are. */
    fun reads(
        name: String,
        arguments: List<String>
    ): Boolean {
        val inPlace = name in AWK && arguments.any { INPLACE in it }
        return name in TABLE && !inPlace && FileWriters.written(listOf(name) + arguments).isEmpty()
    }

    private val AWK = setOf("awk", "gawk", "mawk", "nawk")
    private val TABLE =
        buildSet {
            addAll(listOf("cat", "less", "more", "head", "tail", "nl", "bat", "wc", "ls", "tree", "stat", "file", "du"))
            addAll(listOf("od", "xxd", "diff", "cmp", "sha256sum", "shasum", "md5", "md5sum", "sort", "uniq", "cut"))
            addAll(listOf("column", "tr", "grep", "egrep", "fgrep", "rg", "jq", "realpath", "readlink", "basename"))
            addAll(listOf("dirname", "test", "[", "echo", "printf", "print", "true", "false", ":", "pwd", "which"))
            addAll(listOf("type", "whereis", "man", "help", "sed", "gsed"))
            addAll(AWK)
            addAll(ShellDirectories.MOVES)
        }
    private const val INPLACE = "inplace"
}

// ADR-016 the options of cp, mv, and install that place the copies, as getopt reads them. directory is the value of
// -t or --target-directory, plain is true with -T or --no-target-directory, and values holds the indexes of the words
// that are the values of options. A group of short options ends at a letter that takes a value. The value is the rest
// of the group, or else the next word. getopt also accepts a prefix of the name of a long option
private class CopyOptions(
    arguments: List<String>
) {
    var directory: String? = null
        private set
    var plain = false
        private set
    val values = mutableSetOf<Int>()

    init {
        arguments.takeWhile { it != "--" }.forEachIndexed { index, word ->
            when {
                index in values || !word.startsWith("-") -> Unit
                word.startsWith("--") -> long(word, arguments.getOrNull(index + 1), index)
                else -> short(word.drop(1), arguments.getOrNull(index + 1), index)
            }
        }
    }

    private fun long(
        word: String,
        next: String?,
        index: Int
    ) {
        val name = word.substringBefore('=')
        val target = name.length >= MIN_TARGET && TARGET.startsWith(name)
        if ('=' !in word && (target || name in VALUED_LONG)) values += index + 1
        if (target) directory = if ('=' in word) word.substringAfter('=') else next
        if (name.length >= MIN_NO_TARGET && NO_TARGET.startsWith(name)) plain = true
    }

    private fun short(
        letters: String,
        next: String?,
        index: Int
    ) {
        val at = letters.indexOfFirst { it in VALUED_SHORT }
        if ('T' in (if (at < 0) letters else letters.take(at))) plain = true
        if (at >= 0) {
            val rest = letters.drop(at + 1)
            if (rest.isEmpty()) values += index + 1
            if (letters[at] == 't') directory = rest.ifEmpty { next }
        }
    }

    private companion object {
        private const val TARGET = "--target-directory"
        private const val NO_TARGET = "--no-target-directory"
        private const val MIN_TARGET = 3
        private const val MIN_NO_TARGET = 6
        private const val VALUED_SHORT = "gmoSt"
        private val VALUED_LONG = setOf("--suffix", "--mode", "--owner", "--group", "--strip-program")
    }
}

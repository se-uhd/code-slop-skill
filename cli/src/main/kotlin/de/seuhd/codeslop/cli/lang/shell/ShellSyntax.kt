package de.seuhd.codeslop.cli.lang.shell

import de.seuhd.codeslop.cli.lang.SourceFile

internal data class Place(
    val owner: ShellNode? = null,
    val last: Boolean = false,
    val condition: Boolean = false,
    val substitution: ShellNode? = null,
    val background: Boolean = false,
    val piped: Boolean = false
)

/**
 * A statement of a shell file: a command with its `!`, its redirections, and its `&`. A list, such as `a && b` or the
 * pipeline `a | b`, is a statement with its [operator] and the statements [left] and [right]. [parent] is the operator
 * of the list whose operand the statement is.
 */
class ShellStatement internal constructor(
    val node: ShellNode,
    private val place: Place,
    val parent: String?
) {
    val start: Int = node.start
    val end: Int = node.end
    val negated: Boolean get() = node.flag("Negated")

    /** The declaration of the function or the Bats test whose body holds the statement, or null at the top level. */
    val owner: ShellNode? get() = place.owner

    /** Whether the statement gives the status of the body of [owner]: it is the last one, also of a last compound. */
    val last: Boolean get() = place.last
    val condition: Boolean get() = place.condition
    val substitution: ShellNode? get() = place.substitution
    val background: Boolean get() = place.background

    /** Whether the output of the statement goes into a pipe, also from a compound around it. */
    val piped: Boolean get() = place.piped

    var operator: String? = null
        internal set
    var left: ShellStatement? = null
        internal set
    var right: ShellStatement? = null
        internal set

    /** The command of a statement that is not a list or a compound. */
    var command: ShellCommand? = null
        internal set

    /** The first statement of the list, such as `a` in `a && b || c`, or the statement itself. */
    val first: ShellStatement get() = left?.first ?: this

    /** The statement whose status the list returns, such as `c` in `a && b || c`, or the statement itself. */
    val final: ShellStatement get() = right?.final ?: this

    /**
     * The statements of the list whose failure becomes the status of the list: both operands of `&&`, the right
     * operand of `||` and of a pipe, or the statement itself, such as `a` and `b` in `a && b`.
     */
    val exposed: List<ShellStatement>
        get() =
            when (operator) {
                null -> listOf(this)
                AND -> left?.exposed.orEmpty() + right?.exposed.orEmpty()
                else -> right?.exposed.orEmpty()
            }

    companion object {
        const val AND = "&&"
        const val OR = "||"
        val PIPES = setOf("|", "|&")
    }
}

/**
 * A command of a shell file: a simple command, a test in `[[ ]]`, an arithmetic command in `(( ))`, a declaration such
 * as `local`, or `let`. The [words] of a test or an arithmetic command start with `[[` or `((` and hold its operands
 * and operators, such as `[[`, `$output`, `!=`, `x`, `]]`. A declaration starts with its keyword, such as `local`.
 * [assigns] holds the assignments before a simple command, such as `TZ=UTC` in `TZ=UTC date`.
 */
class ShellCommand internal constructor(
    private val node: ShellNode,
    val statement: ShellStatement,
    val words: List<ShellWord>,
    val assigns: List<ShellWord>,
    /** The names that the command assigns, such as `x` in `x=1` or in `local x=$(f)`. */
    val assigned: List<String>
) {
    val start: Int = node.start
    val end: Int = node.end
    val name: String get() = words.firstOrNull()?.value.orEmpty()
    val arguments: List<ShellWord> get() = words.drop(1)

    /** Whether the command runs [program], also by a path such as `/bin/sleep`. */
    fun runs(program: String): Boolean = name == program || name.endsWith("/$program")

    /**
     * The reads of variables in the command, outside its command substitutions: each `$name` or `${name...}` and each
     * name in arithmetic, but not the target of an assignment in arithmetic, such as `x` in `(( x = 1 ))`.
     */
    val parameters: List<ShellParameter> by lazy {
        buildList { (listOf(node) + statement.node.nodes("Redirs")).forEach { parameters(it, false, this) } }
    }

    private fun parameters(
        node: ShellNode,
        arithmetic: Boolean,
        found: MutableList<ShellParameter>
    ) {
        val inside = arithmetic || node.type in ARITHMETIC
        val value = node.string("Value")
        val assigns = node.type == "BinaryArithm" && node.string("Op") in ASSIGNMENTS
        when (node.type) {
            "CmdSubst", "ProcSubst", "SglQuoted" -> {
                return
            }

            "ParamExp" -> {
                node.node("Param")?.let { found += ShellParameter(it.string("Value").orEmpty(), it.start, inside) }
            }

            "Lit" -> {
                if (inside && value != null && NAME.matches(value)) found += ShellParameter(value, node.start, true)
            }
        }
        val children = if (assigns) listOfNotNull(node.node("Y")) else node.children
        children.forEach { parameters(it, inside, found) }
    }

    private companion object {
        private val ARITHMETIC = setOf("ArithmExp", "ArithmCmd", "BinaryArithm", "UnaryArithm", "ParenArithm")
        private val ASSIGNMENTS = setOf("=", "+=", "-=", "*=", "/=", "%=", "<<=", ">>=", "&=", "|=", "^=")
        private val NAME = Regex("""[A-Za-z_][A-Za-z0-9_]*""")
    }
}

/** A read of the variable [name] at [offset], inside an arithmetic expansion or command when [arithmetic] is set. */
data class ShellParameter(
    val name: String,
    val offset: Int,
    val arithmetic: Boolean
)

/**
 * A word of a shell command from [start] to [end]. [value] is its text after the quotes and escapes are removed, or
 * null when it holds an expansion, such as `$x` or `$(f)`. [glob] holds one `*` for each run of expansions, and
 * [unquoted] keeps the text of each expansion without its quotes.
 */
class ShellWord internal constructor(
    val start: Int,
    val end: Int,
    private val parts: List<Part>
) {
    internal class Part(
        val literal: String?,
        val text: String,
        /** The offset of a command substitution that is this part, or -1. */
        val substitution: Int = -1
    )

    val value: String? = if (parts.all { it.literal != null }) parts.joinToString("") { it.literal.orEmpty() } else null

    val glob: String
        get() =
            buildString {
                for (part in parts) {
                    if (part.literal != null) {
                        append(part.literal)
                    } else if (lastOrNull() != '*') {
                        append('*')
                    }
                }
            }

    val unquoted: String get() = parts.joinToString("") { it.literal ?: it.text.filter { c -> c != '"' && c != '\'' } }

    /** The offsets of the word as a range of the text. */
    val range: IntRange get() = start until end

    /** The text of the first part when it is an expansion without its quotes, such as `$BATS_TEST_DIRNAME`. */
    val leading: String? get() =
        parts
            .firstOrNull()
            ?.takeIf { it.literal == null }
            ?.text
            ?.filter { it != '"' }

    /** [glob] without the first part. */
    val rest: String get() = ShellWord(start, end, parts.drop(1)).glob

    /** The offsets of the command substitutions that are parts of the word itself, also in double quotes. */
    val substitutions: List<Int> get() = parts.map { it.substitution }.filter { it >= 0 }

    companion object {
        internal fun token(
            start: Int,
            text: String
        ) = ShellWord(start, start + text.length, listOf(Part(text, text)))
    }
}

/**
 * A function or a Bats test: its [name], the [declaration], the offset of the name, and the statement of the body.
 * A function counts as a test when its line ends with `{ # @test`, as `bats-preprocess` reads it.
 */
class ShellBody internal constructor(
    val name: String,
    val declaration: ShellNode,
    val nameStart: Int,
    val body: ShellNode,
    val test: Boolean
) {
    val start: Int = declaration.start
}

internal class Walker(
    private val file: SourceFile
) {
    val statements = mutableListOf<ShellStatement>()
    val commands = mutableListOf<ShellCommand>()
    val bodies = mutableListOf<ShellBody>()
    val substitutions = mutableListOf<Pair<ShellNode, ShellCommand?>>()

    fun list(
        nodes: List<ShellNode>,
        place: Place
    ): List<ShellStatement> =
        nodes.mapIndexed { index, node -> statement(node, place.copy(last = place.last && index == nodes.lastIndex)) }

    private fun statement(
        node: ShellNode,
        outer: Place,
        parent: String? = null
    ): ShellStatement {
        val place = outer.copy(background = outer.background || node.flag("Background") || node.flag("Coprocess"))
        val statement = ShellStatement(node, place, parent)
        statements += statement
        node.nodes("Redirs").forEach { substitutions(it, place) }
        val command = node.node("Cmd") ?: return statement
        if (command.type in SIMPLE) simple(command, statement, place) else compound(command, statement, place)
        return statement
    }

    private fun compound(
        command: ShellNode,
        statement: ShellStatement,
        place: Place
    ) {
        when (command.type) {
            "BinaryCmd" -> {
                binary(command, statement, place)
            }

            "Block", "Subshell" -> {
                list(command.nodes("Stmts"), place)
            }

            "IfClause" -> {
                branches(command, place)
            }

            "WhileClause" -> {
                loop(command, place)
            }

            "ForClause" -> {
                substitutions(command.node("Loop"), place)
                list(command.nodes("Do"), place)
            }

            "CaseClause" -> {
                cases(command, place)
            }

            "FuncDecl", "TestDecl" -> {
                declaration(command, place)
            }

            "TimeClause", "CoprocClause" -> {
                command.node("Stmt")?.let { statement(it, place) }
            }
        }
    }

    private fun simple(
        node: ShellNode,
        statement: ShellStatement,
        place: Place
    ) {
        val words = Words.of(node, file.text)
        val command = ShellCommand(node, statement, words, Words.assigns(node, file.text), assigned(node))
        statement.command = command
        commands += command
        substitutions(node, place)
    }

    private fun assigned(node: ShellNode): List<String> =
        (node.nodes("Assigns") + if (node.type == "DeclClause") node.nodes("Args") else emptyList())
            .filter { !it.flag("Naked") }
            .mapNotNull { it.node("Name")?.string("Value") }

    private fun binary(
        node: ShellNode,
        statement: ShellStatement,
        place: Place
    ) {
        val operator = node.string("Op")
        statement.operator = operator
        val piped = place.piped || operator in ShellStatement.PIPES
        statement.left = node.node("X")?.let { statement(it, place.copy(last = false, piped = piped), operator) }
        statement.right = node.node("Y")?.let { statement(it, place, operator) }
    }

    private fun branches(
        node: ShellNode,
        place: Place
    ) {
        list(node.nodes("Cond"), place.copy(condition = true, last = false))
        list(node.nodes("Then"), place)
        node.node("Else")?.let { branches(it, place) }
    }

    private fun loop(
        node: ShellNode,
        place: Place
    ) {
        list(node.nodes("Cond"), place.copy(condition = true, last = false))
        list(node.nodes("Do"), place)
    }

    private fun cases(
        node: ShellNode,
        place: Place
    ) {
        substitutions(node.node("Word"), place)
        for (item in node.nodes("Items")) {
            item.nodes("Patterns").forEach { substitutions(it, place) }
            list(item.nodes("Stmts"), place)
        }
    }

    private fun declaration(
        node: ShellNode,
        place: Place
    ) {
        val body = node.node("Body") ?: return
        val name = node.node("Name")
        val description = node.node("Description")?.let { Words.word(it, file.text) }
        val line = file.lines.getOrElse(file.lineOf(node.start) - 1) { "" }
        val test = node.type == "TestDecl" || MARKED_TEST.containsMatchIn(line)
        val label = name?.string("Value") ?: description?.value ?: description?.unquoted.orEmpty()
        bodies += ShellBody(label, node, name?.start ?: node.start, body, test)
        statement(body, Place(owner = node, last = true, substitution = place.substitution))
    }

    private fun substitutions(
        node: ShellNode?,
        place: Place
    ) {
        for (child in node?.children.orEmpty()) {
            if (child.type == "CmdSubst" || child.type == "ProcSubst") {
                val before = commands.size
                list(child.nodes("Stmts"), place.copy(substitution = child, last = false, condition = false))
                substitutions += child to commands.getOrNull(before)
            } else {
                substitutions(child, place)
            }
        }
    }

    private companion object {
        private val SIMPLE = setOf("CallExpr", "TestClause", "ArithmCmd", "DeclClause", "LetClause")

        // External: https://github.com/bats-core/bats-core/blob/v1.14.0/libexec/bats-core/bats-preprocess the pattern
        // of BATS_TEST_PATTERN_COMMENT, by which bats reads a function whose line ends with { # @test as a test
        private val MARKED_TEST = Regex("""[ \t]*[^ \t()]+[ \t]*\(?\)?[ \t]+\{[ \t]+#[ \t]*@test[ \t]*$""")
    }
}

internal object Words {
    private val NAMES = mapOf("TestClause" to ("[[" to "]]"), "ArithmCmd" to ("((" to "))"))

    /** The words of the command [node]: the arguments, or the operands and operators of a test, with its brackets. */
    fun of(
        node: ShellNode,
        text: String
    ): List<ShellWord> =
        when (node.type) {
            "CallExpr" -> {
                node.nodes("Args").map { word(it, text) }
            }

            "DeclClause" -> {
                listOfNotNull(node.node("Variant")?.let(::literal)) + node.nodes("Args").map { assign(it, text) }
            }

            "LetClause" -> {
                listOf(ShellWord.token(node.start, "let")) + node.nodes("Exprs").flatMap { flatten(it, text) }
            }

            else -> {
                val [open, close] = NAMES.getValue(node.type.orEmpty())
                buildList {
                    add(ShellWord.token(node.start, open))
                    addAll(flatten(node.node("X"), text))
                    add(ShellWord.token(node.end - close.length, close))
                }
            }
        }

    /** The assignments before a simple command, each as a word such as `TZ=UTC`. */
    fun assigns(
        node: ShellNode,
        text: String
    ): List<ShellWord> = if (node.type == "CallExpr") node.nodes("Assigns").map { assign(it, text) } else emptyList()

    fun word(
        node: ShellNode,
        text: String
    ): ShellWord = ShellWord(node.start, node.end, parts(node, text, quoted = false))

    private fun literal(node: ShellNode): ShellWord = ShellWord.token(node.start, node.string("Value").orEmpty())

    private fun assign(
        node: ShellNode,
        text: String
    ): ShellWord {
        val value = node.node("Value")
        val name = node.node("Name")?.string("Value").orEmpty()
        if (node.flag("Naked")) return value?.let { word(it, text) } ?: ShellWord.token(node.start, name)
        val head = name + if (node.flag("Append")) "+=" else "="
        val parts = listOf(ShellWord.Part(head, head)) + value?.let { parts(it, text, quoted = false) }.orEmpty()
        return ShellWord(node.start, node.end, parts)
    }

    private fun flatten(
        node: ShellNode?,
        text: String
    ): List<ShellWord> {
        node ?: return emptyList()
        val at = node.offset("OpPos").takeIf { it >= 0 } ?: node.start
        val operator = node.string("Op")?.let { ShellWord.token(at, it) }
        return when (node.type) {
            "BinaryTest", "BinaryArithm" -> {
                listOf(flatten(node.node("X"), text), listOfNotNull(operator), flatten(node.node("Y"), text)).flatten()
            }

            "UnaryTest", "UnaryArithm" -> {
                listOfNotNull(operator) + flatten(node.node("X"), text)
            }

            "ParenTest", "ParenArithm" -> {
                flatten(node.node("X"), text)
            }

            else -> {
                listOf(word(node, text))
            }
        }
    }

    private fun parts(
        node: ShellNode,
        text: String,
        quoted: Boolean
    ): List<ShellWord.Part> =
        node.nodes("Parts").flatMap { part ->
            when (part.type) {
                "Lit" -> {
                    listOf(ShellWord.Part(unescaped(part.string("Value").orEmpty(), quoted), ""))
                }

                "SglQuoted" -> {
                    listOf(quoted(part, text))
                }

                "DblQuoted" -> {
                    parts(part, text, quoted = true)
                }

                else -> {
                    val substitution = if (part.type == "CmdSubst") part.start else -1
                    listOf(ShellWord.Part(null, text.substring(part.start, part.end), substitution))
                }
            }
        }

    private fun quoted(
        part: ShellNode,
        text: String
    ): ShellWord.Part {
        val value = part.string("Value").orEmpty()
        val literal = if (part.flag("Dollar")) ansiC(value) else value
        return ShellWord.Part(literal, text.substring(part.start, part.end))
    }

    // External: https://www.gnu.org/software/bash/manual/html_node/ANSI_002dC-Quoting.html the escapes of $'...'. An
    // escape of a code point, such as \x41 or \101, or of a control character, such as \cA, gives no value
    private fun ansiC(value: String): String? {
        val out = StringBuilder()
        var index = 0
        while (index < value.length) {
            val c = value[index]
            val escaped = if (c == '\\') ANSI_C[value.getOrNull(index + 1)] ?: return null else c
            out.append(escaped)
            index += if (c == '\\') 2 else 1
        }
        return out.toString()
    }

    private val ANSI_C =
        mapOf(
            'a' to '\u0007',
            'b' to '\b',
            'e' to '\u001b',
            'E' to '\u001b',
            'f' to '\u000c',
            'n' to '\n',
            'r' to '\r',
            't' to '\t',
            'v' to '\u000b',
            '\\' to '\\',
            '\'' to '\'',
            '"' to '"',
            '?' to '?'
        )

    // External: https://www.gnu.org/software/bash/manual/html_node/Quoting.html a backslash outside quotes escapes the
    // next character, and in double quotes only $, a backquote, ", \, and a line feed. A line feed after it goes away
    private fun unescaped(
        value: String,
        quoted: Boolean
    ): String {
        if ('\\' !in value) return value
        val out = StringBuilder()
        var index = 0
        while (index < value.length) {
            val next = value.getOrNull(index + 1)
            if (value[index] == '\\' && escapes(next, quoted)) {
                if (next != '\n') out.append(next)
                index += 2
            } else {
                out.append(value[index++])
            }
        }
        return out.toString()
    }

    private fun escapes(
        next: Char?,
        quoted: Boolean
    ): Boolean = next != null && (!quoted || next in ESCAPED)

    private const val ESCAPED = "$`\"\\\n"
}

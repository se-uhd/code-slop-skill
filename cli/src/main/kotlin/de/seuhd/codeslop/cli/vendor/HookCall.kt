package de.seuhd.codeslop.cli.vendor

import de.seuhd.codeslop.cli.lang.ShellCommands
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.shell.ShellLanguage

// ADR-016 whether an own hook pre-push runs code-slop-pre-push, read from the form of the script, with the limits of
// docs/review-before-a-push.md, "Hooks"
internal class HookCall(
    private val text: String
) {
    private val commands = ShellCommands(SourceFile(Layout.PRE_PUSH, ShellLanguage(), text)).logical
    private val bodies = commands.map(::body)

    /** Whether a command of the script runs the copy before the script ends, so that its exit code stops the push. */
    fun found(): Boolean = commands.indices.firstNotNullOfOrNull(Reader()::step) == true

    private inner class Reader {
        private var depth = 0
        private var skip: String? = null
        private var operator: String? = null
        private var errexit = SHEBANG_ERREXIT.containsMatchIn(text.lineSequence().first())

        /** True when the command [index] runs the copy, false when it ends the script, and null otherwise. */
        fun step(index: Int): Boolean? {
            val command = commands[index]
            val words = words(command)
            val reserved = words.takeWhile { it in RESERVED }
            val body = bodies[index]
            depth += reserved.filter { it in OPENERS }.size
            depth -= reserved.filter { it in CLOSERS }.size
            val live = skip == null
            if (live && body.firstOrNull() == "set") errexit = afterSet(body.drop(1), errexit)
            val result =
                when {
                    live && runs(body) && stops(index) -> true
                    live && unconditional() && ends(body) -> false
                    else -> null
                }
            skip = skipping(command.operator, body)
            operator = command.operator
            return result
        }

        private fun unconditional(): Boolean = depth == 0 && operator !in AND_OR

        // ADR-016 the exit code of the call stops the push at the end of the script, with || exit, or with set -e
        private fun stops(index: Int): Boolean {
            val next = bodies.getOrNull(index + 1).orEmpty()
            return when (commands[index].operator) {
                "&", "|", AND -> false
                OR -> next.firstOrNull() == "exit" && next.getOrNull(1) != "0"
                else -> bodies[index].firstOrNull() == "exec" || errexit || bodies.drop(index + 1).flatten().isEmpty()
            }
        }

        private fun skipping(
            next: String?,
            body: List<String>
        ): String? =
            when {
                next !in AND_OR -> null
                skip != null -> skip.takeIf { it == next }
                body == listOf("false") && next == AND -> AND
                body.size == 1 && body[0] in TRUE && next == OR -> OR
                else -> null
            }
    }

    private fun words(command: ShellCommands.Command): List<String> =
        command.words.map { word -> word.filterNot { it == '"' || it == '\'' } }

    private fun body(command: ShellCommands.Command): List<String> =
        words(command).dropWhile { it in RESERVED }.dropWhile(ASSIGNMENT::matches)

    private fun afterSet(
        options: List<String>,
        before: Boolean
    ): Boolean =
        (options + "").zipWithNext().fold(before) { on, (option, next) ->
            when {
                option == "-o" && next == ERREXIT -> true
                option == "+o" && next == ERREXIT -> false
                SHORT_ERREXIT.matches(option) -> option.startsWith("-")
                else -> on
            }
        }

    private fun runs(body: List<String>): Boolean {
        val words = body.dropWhile { it in WRAPPERS }
        val name = words.firstOrNull()?.substringAfterLast('/')
        return name == Layout.CALLED_PRE_PUSH || (name in SHELLS && script(words.drop(1)))
    }

    private fun script(arguments: List<String>): Boolean {
        var index = 0
        while (OPTION.matches(arguments.getOrNull(index).orEmpty())) {
            if (STRING_OPTION.matches(arguments[index])) return false
            index += if (arguments[index] in VALUED) 2 else 1
        }
        return arguments.getOrNull(index)?.substringAfterLast('/') == Layout.CALLED_PRE_PUSH
    }

    private fun ends(body: List<String>): Boolean =
        body.firstOrNull() == "exit" ||
            (body.firstOrNull() == "exec" && body.drop(1).firstOrNull { !REDIRECTION.matches(it) } != null)

    private companion object {
        private const val AND = "&&"
        private const val OR = "||"
        private val AND_OR = setOf(AND, OR)
        private val ASSIGNMENT = Regex("""[A-Za-z_][A-Za-z0-9_]*=.*""")
        private val REDIRECTION = Regex("""[0-9]*[<>].*""")
        private val OPENERS = setOf("if", "while", "until", "for", "select", "case", "{")
        private val CLOSERS = setOf("fi", "done", "esac", "}")
        private val RESERVED =
            buildSet {
                addAll(OPENERS)
                addAll(CLOSERS)
                addAll(listOf("!", "then", "else", "elif", "do"))
            }
        private val TRUE = setOf("true", ":")
        private val WRAPPERS = setOf("exec", "command", "builtin", "nohup", "time")
        private val SHELLS = setOf("sh", "bash", "dash", "ksh", "zsh")
        private val OPTION = Regex("""[-+].+""")
        private val STRING_OPTION = Regex("""-[^-]*c.*""")
        private const val ERREXIT = "errexit"
        private val SHORT_ERREXIT = Regex("""[-+][A-Za-z]*e[A-Za-z]*""")
        private val SHEBANG_ERREXIT = Regex("""^#!\S+(\s+\S+)*\s+-[A-Za-z]*e""")
        private val VALUED = setOf("-o", "+o", "-O", "+O", "--rcfile", "--init-file")
    }
}

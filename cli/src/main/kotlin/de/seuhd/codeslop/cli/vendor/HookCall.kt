package de.seuhd.codeslop.cli.vendor

import de.seuhd.codeslop.cli.lang.ShellCommands
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.shell.ShellLanguage

// ADR-016 whether an own hook pre-push runs code-slop-pre-push, read from the form of the script, with the limits of
// docs/review-before-a-push.md, "Hooks"
internal class HookCall(
    text: String
) {
    private val commands = ShellCommands(SourceFile(Layout.PRE_PUSH, ShellLanguage(), text)).logical

    /** Whether a command of the script runs the copy before the script ends. */
    fun found(): Boolean = commands.firstNotNullOfOrNull(Reader()::step) == true

    private inner class Reader {
        private var depth = 0
        private var skip: String? = null
        private var operator: String? = null

        /** True when [command] runs the copy, false when it ends the script, and null otherwise. */
        fun step(command: ShellCommands.Command): Boolean? {
            val words = command.words.map { word -> word.filterNot { it == '"' || it == '\'' } }
            val reserved = words.takeWhile { it in RESERVED }
            val body = words.drop(reserved.size).dropWhile(ASSIGNMENT::matches)
            depth += reserved.count { it in OPENERS } - reserved.count { it in CLOSERS }
            val live = skip == null
            val result =
                when {
                    live && runs(body) -> true
                    live && unconditional() && ends(body) -> false
                    else -> null
                }
            skip = skipping(command.operator, body)
            operator = command.operator
            return result
        }

        private fun unconditional(): Boolean = depth == 0 && operator !in AND_OR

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

    private fun runs(body: List<String>): Boolean {
        val words = body.dropWhile { it in WRAPPERS }
        val name = words.firstOrNull()?.substringAfterLast('/') ?: return false
        return name == Layout.CALLED_PRE_PUSH || (name in SHELLS && script(words.drop(1)))
    }

    private fun script(arguments: List<String>): Boolean {
        var index = 0
        var string = false
        while (index < arguments.size && arguments[index].length > 1 && arguments[index][0] in "-+") {
            string = string || STRING_OPTION.matches(arguments[index])
            index += if (arguments[index] in VALUED) 2 else 1
        }
        return !string && arguments.getOrNull(index)?.substringAfterLast('/') == Layout.CALLED_PRE_PUSH
    }

    private fun ends(body: List<String>): Boolean =
        body.firstOrNull() == "exit" || (body.firstOrNull() == "exec" && body.drop(1).any { !REDIRECTION.matches(it) })

    private companion object {
        private const val AND = "&&"
        private const val OR = "||"
        private val AND_OR = setOf(AND, OR)
        private val ASSIGNMENT = Regex("""[A-Za-z_][A-Za-z0-9_]*=.*""")
        private val REDIRECTION = Regex("""[0-9]*[<>].*""")
        private val OPENERS = setOf("if", "while", "until", "for", "select", "case", "{")
        private val CLOSERS = setOf("fi", "done", "esac", "}")
        private val RESERVED = OPENERS + CLOSERS + setOf("!", "then", "else", "elif", "do")
        private val TRUE = setOf("true", ":")
        private val WRAPPERS = setOf("exec", "command", "builtin", "nohup", "time")
        private val SHELLS = setOf("sh", "bash", "dash", "ksh", "zsh")
        private val STRING_OPTION = Regex("""-[^-]*c.*""")
        private val VALUED = setOf("-o", "+o", "-O", "+O", "--rcfile", "--init-file")
    }
}

package de.seuhd.codeslop.cli.lang

/**
 * Reads the words before the name of a shell command: `!`, assignments, redirections with their targets, such as
 * `>&2` or `> out`, `time`, the reserved words before a command, `{`, `(`, and a function head. A function head is
 * `setup () {`, `function setup {`, or the bats `@test "x" {`. The shell adapter finds function heads in the source
 * text with [NAME] and [PARENTHESES].
 */
object ShellHeads {
    /** The pattern of a function name. */
    const val NAME = """[A-Za-z_][\w:-]*"""

    /** The pattern of the parentheses after a function name, with optional spaces and tabs. */
    const val PARENTHESES = """[ \t]*\([ \t]*\)"""

    /**
     * The reserved words that close a compound command. The `)` that closes a subshell is not a word
     * ([ShellCommands.Command]).
     */
    val CLOSERS = setOf("fi", "done", "esac", "}")

    /**
     * Whether the command in [words] is part of an `if`, `elif`, `while`, or `until` condition: whether the last of
     * these keywords and of `then`, `do`, and `else` before the command name is a condition keyword. Without one, the
     * result is [previous], the result for the command before.
     */
    fun condition(
        words: List<String>,
        previous: Boolean
    ): Boolean {
        val head = if (words.any(::keyword)) words.take(length(words)) else emptyList()
        return head.lastOrNull(::keyword)?.let { it in CONDITIONS } ?: previous
    }

    private fun keyword(word: String): Boolean = word in CONDITIONS || word in BODIES

    /**
     * [words] without the leading assignments and wrappers, such as `jq` for `env -u X jq`. A wrapper counts when it
     * passes on the exit status ([ShellWrappers.Wrapper.status]), and so does each word in [more], such as the bats
     * `run`, with its options. Empty when an option does not run a command, as in `command -v`.
     */
    fun unwrapped(
        words: List<String>,
        more: Set<String> = emptySet()
    ): List<String> {
        var rest = words
        while (true) {
            val word = rest.firstOrNull() ?: return rest
            val wrapper = ShellWrappers.of(word)?.takeIf { it.status }
            rest =
                when {
                    word in more -> rest.drop(1).dropWhile { it.startsWith("-") }
                    ASSIGNMENT.matches(word) -> rest.drop(1)
                    wrapper != null -> wrapper.command(rest.drop(1)).orEmpty()
                    else -> return rest
                }
        }
    }

    /** The number of words in [words] before the command name, counted in one pass. */
    fun length(words: List<String>): Int {
        var at = 0
        var step = if (words.isEmpty()) 0 else skip(words, 0)
        while (step > 0) {
            at += step
            step = if (at < words.size) skip(words, at) else 0
        }
        return at
    }

    private fun skip(
        words: List<String>,
        at: Int
    ): Int {
        val word = words[at]
        val prefix = prefix(words, at)
        return when {
            prefix > 0 -> prefix
            word == "time" -> if (words.getOrNull(at + 1) == "-p") 2 else 1
            word == "function" && at + 1 < words.size -> 2 + parentheses(words, at + 2)
            word == "@test" && words.getOrNull(at + 2) == "{" -> TEST_HEAD
            HEAD.matches(word) -> 1
            FUNCTION.matches(word) -> parentheses(words, at + 1).let { if (it > 0) it + 1 else 0 }
            else -> 0
        }
    }

    private fun prefix(
        words: List<String>,
        at: Int
    ): Int {
        val word = words[at]
        val target =
            ShellCommands.REDIRECTION
                .matchEntire(word)
                ?.groupValues
                ?.get(1)
        return when {
            word in PREFIXES || ASSIGNMENT.matches(word) -> 1
            target == null -> 0
            target.isEmpty() -> minOf(2, words.size - at)
            else -> 1
        }
    }

    private fun parentheses(
        words: List<String>,
        at: Int
    ): Int =
        when {
            words.getOrNull(at)?.let(EMPTY::matches) == true -> 1
            words.getOrNull(at) == "(" && words.getOrNull(at + 1)?.let(CLOSE::matches) == true -> 2
            else -> 0
        }

    private const val TEST_HEAD = 3

    /** Matches a word before a command that assigns a variable or an array element, as `X=1`, `X+=1`, or `a[1]=x`. */
    val ASSIGNMENT = Regex("""^[A-Za-z_][A-Za-z0-9_]*(\[[^]]*])?\+?=.*""", RegexOption.DOT_MATCHES_ALL)
    private val CONDITIONS = setOf("if", "elif", "while", "until")
    private val BODIES = setOf("then", "do", "else")
    private val PREFIXES =
        buildSet {
            addAll(CONDITIONS)
            addAll(BODIES)
            addAll(listOf("!", "{", "("))
        }

    /** The reserved words that open, continue, or close a compound command, such as `if`, `then`, `{`, and `fi`. */
    val RESERVED =
        buildSet {
            addAll(CONDITIONS)
            addAll(BODIES)
            addAll(CLOSERS)
            addAll(listOf("!", "{"))
        }
    private val FUNCTION = Regex(NAME)
    private val HEAD = Regex("""$NAME\(\)[{(]?""")
    private val EMPTY = Regex("""\(\)[{(]?""")
    private val CLOSE = Regex("""\)[{(]?""")
}

package de.seuhd.codeslop.cli.lang

import de.seuhd.codeslop.cli.util.Glob
import java.nio.file.Files
import java.nio.file.Path
import java.util.ServiceLoader

/**
 * What the core needs from a programming language or a format of configuration files: the file names, extensions, and
 * interpreters, the patterns of test files, and the syntax of comments and string literals. Each adapter is a service
 * in `META-INF/services`, so that a new language adds an adapter and changes no other code.
 */
interface LanguageAdapter {
    /** The name of the language in the profiles, such as `kotlin`. */
    val id: String

    /** The names of the language and its commands, such as `Go` and `go test`, which no general rule may use. */
    val names: List<String> get() = listOf(id)

    /** The file extensions of the language, or none for a format that only [fileNames] name, such as newsyslog.conf. */
    val extensions: Set<String> get() = emptySet()

    /**
     * The globs of the files of the language whatever their extension, such as `Dockerfile`. A glob without `/` matches
     * the name of a file in any directory.
     */
    val fileNames: List<String> get() = emptyList()

    /** The patterns of the paths of test files, relative to the root of a repository, or none without a convention. */
    val testPatterns: List<Regex> get() = emptyList()

    /**
     * Whether the test scanner reads the test files of the language. The other checks use the [testPatterns] in either
     * case, such as `check-messages`, which leaves out the messages of the tests.
     */
    val scanned: Boolean get() = true

    /** A path of a test file that [testPatterns] match, where the test of the profiles puts each example. */
    val exampleTestPath: String? get() = null
    val syntax: Syntax

    /**
     * The names of the interpreters of the language, such as `python`, by which the shebang of a script without an
     * extension names its language. A version at the end of a name, as in `python3.12`, does not count.
     */
    val interpreters: List<String> get() = emptyList()

    /**
     * The languages whose tests run the code of this language, such as the shell for jq, whose modules a script runs
     * through `jq`. The test scanner compares the texts of such a test with the production code of both languages.
     */
    val testedThrough: Set<String> get() = emptySet()

    /**
     * The globs of the generated files and of the code of other projects relative to the root of a repository. The
     * scanner skips them, such as the files under `build` in the root or a vendored package. A directory of the same
     * name deeper in the tree holds sources, such as a package.
     */
    val generated: List<String> get() = emptyList()

    /**
     * The reserved words of the language that start no call and end an operand, besides those of every language, such
     * as `assert` and `and` of Python.
     */
    val reserved: Set<String> get() = emptySet()

    /**
     * The pattern of the head of a declaration of a named function, with the name in the group `name`, such as
     * `fun total` of Kotlin, or null when no rule reads the functions of the language. [Functions] finds the body after
     * the head.
     */
    val functions: Regex? get() = null

    /**
     * The patterns of the paths, relative to the root, of the files that the code of [file] loads by a path, such as
     * `load helper` in bats. Go, Kotlin, and Swift name a package or a type instead of a file, and load none.
     */
    fun loads(file: SourceFile): List<Regex> = emptyList()

    /**
     * How a command of one of the [interpreters] takes a program in its arguments, such as `awk '{ print $1 }'`. The
     * lexer of the shell reads it to find such a program in a shell script. A language without such a command has none.
     */
    val programs: ProgramArguments? get() = null
}

/**
 * The options of the command of an interpreter that the lexer of the shell reads to find the program in the
 * arguments. A word with one dash can hold several options of one letter, such as `-ne` of perl, and its last letter
 * can take a value from the next word. A value of an option with two dashes can follow a `=`. `--` ends the options.
 */
data class ProgramArguments(
    /** The options whose value is a program, such as `-e` of perl. */
    val program: Set<String> = emptySet(),
    /** The options whose value is the file of the program, such as `-f` of awk: `-` and `/dev/stdin` are stdin. */
    val file: Set<String> = emptySet(),
    /** The other options with values, and the number of values of each, such as 2 of `--arg` of jq. */
    val values: Map<String, Int> = emptyMap(),
    /** The options that take a value only in their own word, such as `-i.bak` of perl, and none after a space. */
    val attached: Set<String> = emptySet(),
    /** Whether the first argument that is no option is the program, as in awk, or the file of it, as in perl. */
    val first: Boolean = true
) {
    /** The programs among the arguments of a command: the indices of the words, and whether stdin is a program. */
    data class Found(
        val words: List<Int>,
        val stdin: Boolean
    )

    /**
     * The programs among [arguments], the words of the source after the name of the interpreter. Without a program in
     * an option or a file, the first argument that is no option is the program, or with [first] off the file of it.
     */
    fun find(arguments: List<String>): Found {
        val reader = Reader(arguments)
        reader.read()
        val given = reader.programOption || reader.files.isNotEmpty()
        val head = reader.positional.firstOrNull()
        val stdin =
            reader.files.any { it in STDIN } ||
                (!first && !given && (head == null || arguments[head] == "-"))
        val programs = if (!given && first && head != null) listOf(head) else reader.programs
        return Found(programs, stdin)
    }

    private inner class Reader(
        private val arguments: List<String>
    ) {
        val programs = mutableListOf<Int>()
        val files = mutableListOf<String>()
        val positional = mutableListOf<Int>()
        var programOption = false
            private set
        private var index = 0

        fun read() {
            var options = true
            while (index < arguments.size) {
                val word = arguments[index]
                when {
                    !options || !word.startsWith("-") || word == "-" -> positional += index
                    word == "--" -> options = false
                    word.startsWith("--") -> option(word.substringBefore('='), word.substringAfter('=', ""))
                    else -> letters(word)
                }
                index++
            }
        }

        private fun letters(word: String) {
            for (at in 1 until word.length) {
                val name = "-${word[at]}"
                val known = name in program || name in file || name in values
                if (!word[at].isLetterOrDigit() || name in attached || known) {
                    if (known) option(name, word.substring(at + 1))
                    return
                }
            }
        }

        private fun option(
            name: String,
            value: String
        ) {
            val next = arguments.getOrNull(index + 1)
            when (name) {
                in program -> {
                    programOption = true
                    if (value.isEmpty() && next != null) programs += ++index
                }

                in file -> {
                    files += value.ifEmpty { next.orEmpty().also { index++ } }
                }

                else -> {
                    index += values[name]?.let { if (value.isEmpty()) it else it - 1 } ?: 0
                }
            }
        }
    }

    private companion object {
        private val STDIN = setOf("-", "/dev/stdin")
    }
}

/**
 * The comments and string literals of a language. A [Syntax.CLike] language has line comments, such as `//` or `#`,
 * and block comments, a [Syntax.Shell] language has `#` comments and heredocs, and [Syntax.Yaml] has `#` comments and
 * the scalars of YAML.
 */
sealed interface Syntax {
    data class CLike(
        val lineComments: List<String>,
        val blockComment: Pair<String, String>?,
        val nestedBlockComments: Boolean,
        val strings: List<StringForm>,
        /** Whether a `/` where an expression starts opens a regular expression literal, as in JavaScript. */
        val regexLiterals: Boolean = false,
        /**
         * Whether the long brackets of Lua delimit strings, `[[ ]]` or `[==[ ]==]` with any number of `=`, and block
         * comments after a line comment marker, such as `--[=[ ]=]`.
         */
        val longBrackets: Boolean = false,
        /**
         * Whether a string literal can open with any number of `#` before its quotes and close with as many after
         * them, as the raw strings of Swift do, such as `##"a "# b"##`.
         */
        val rawHashes: Boolean = false,
        /** The file extensions in which a `<` where an expression starts opens a JSX element, such as `tsx`. */
        val jsx: Set<String> = emptySet(),
        /** Whether a string literal that is a statement of its own documents the code, as a docstring of Python. */
        val docstrings: Boolean = false,
        /** Whether a statement that ends with `:` opens a block of the lines that are indented deeper, as in Python. */
        val indentedBlocks: Boolean = false,
        /** Whether a line comment opens only at the start of a line, after white space, as in a unit of systemd. */
        val lineStartComments: Boolean = false,
        /** Whether a line comment that ends with an odd number of backslashes goes on in the next line, as in jq. */
        val continuedComments: Boolean = false,
        /** Whether a backslash right before a line comment marker makes it text, as in newsyslog.conf. */
        val escapedComments: Boolean = false,
        /**
         * Whether `<<WORD` opens a heredoc whose body, from the next line up to the line that is `WORD`, is a string,
         * as in a Dockerfile. `<<-WORD` allows tabs before `WORD`, and quotes around `WORD` change nothing.
         */
        val heredocs: Boolean = false
    ) : Syntax {
        /** The delimiters of the comment [raw] when it is a block comment, or null for a line comment. */
        fun blockDelimiters(raw: String): Pair<String, String>? {
            val long = if (longBrackets) LONG_COMMENT.find(raw)?.groupValues?.get(1) else null
            return when {
                blockComment != null && raw.startsWith(blockComment.first) -> blockComment
                long != null -> "--[$long[" to "]$long]"
                else -> null
            }
        }

        private companion object {
            private val LONG_COMMENT = Regex("""^--\[(=*)\[""")
        }
    }

    /**
     * The shell: `#` comments, quotes, and heredocs. The command substitutions of a double-quoted string and of the
     * body of a heredoc whose delimiter has no quote, such as `<<EOF`, are code. The body ends at the line that is the
     * delimiter, after the tabs at its start for `<<-`, and the bodies of the heredocs of one line follow each other.
     * The patterns of the clauses of a `case` statement are no code that runs, and a command starts after each. A
     * string or a heredoc can hold the program of another language ([LanguageAdapter.programs]).
     */
    data object Shell : Syntax

    /**
     * YAML: a `#` at the start of a line or after white space opens a comment. A quote opens a scalar only where a
     * value starts, so the apostrophe of `don't` is text, and `''` in single quotes is one quote. The scalar of a block
     * after `|` or `>` holds the lines below that are indented deeper than its key or its `-`.
     */
    data object Yaml : Syntax
}

/** A form of string literal, such as `"..."` with escapes or a raw string in backticks. */
data class StringForm(
    val open: String,
    val close: String = open,
    val escapes: Boolean = true,
    val multiLine: Boolean = false,
    /** Whether the form is a string literal. A quoted identifier, such as a name in backticks, is none. */
    val literal: Boolean = true,
    /**
     * The opening marker and the closing bracket of an interpolation, such as `${` and `}`. The code of the
     * interpolation is code, which can hold strings and comments of its own, and each part between is a literal.
     */
    val interpolation: Pair<String, String>? = null,
    /** The marker of an interpolation of a name without brackets, such as `$` of `"$x"`, or null. */
    val names: String? = null,
    /**
     * Whether the literal closes at the last [close] of a run of quotes, as a raw string of Kotlin does. The quotes
     * before it belong to the content, such as the `"` of `"""a """"`.
     */
    val lastOfRun: Boolean = false,
    /**
     * The prefixes, in any case, of which the form needs one before [open], such as `f` and `rf` of the f-strings of
     * Python. A prefix opens the form only where a word starts, so that `if"a"` holds no f-string. The prefix stays
     * code, as the letters before a quote of another form do.
     */
    val prefixes: List<String> = emptyList(),
    /**
     * The character of an interpolation prefix, such as `$` of `$$"$x $${y}"` in Kotlin. A run of n of them before
     * [open] stays code, and each marker of [interpolation] and [names] then starts with n of them.
     */
    val interpolationPrefix: Char? = null,
    /**
     * Whether an interpolation is a replacement field of a format string, as in Python. A doubled bracket, `{{` or
     * `}}`, stands for itself, and a backslash escapes no bracket. The code of a field ends at a conversion such as
     * `!r`, at the `=` of the debug form, or at the `:` of a format spec, whose fields are interpolations of their own.
     */
    val fields: Boolean = false,
    /** Whether `\N{...}`, the name of a character, is one escape, as in a Python string that is not raw. */
    val namedEscapes: Boolean = false
)

/** The registry of the language adapters. */
object Languages {
    val all: List<LanguageAdapter> by lazy {
        ServiceLoader.load(LanguageAdapter::class.java, LanguageAdapter::class.java.classLoader).toList()
    }

    fun byId(id: String): LanguageAdapter? = all.firstOrNull { it.id == id }

    /**
     * The language among [languages] of the file at [path], by the globs of its [LanguageAdapter.fileNames] or else its
     * extension. A file with neither has the language of the interpreter that its shebang names, such as `#!/bin/bash`.
     * [text] gives the text of the file or its start, and runs only for a file with neither.
     */
    fun of(
        path: String,
        languages: List<LanguageAdapter> = all,
        text: () -> String?
    ): LanguageAdapter? {
        val name = path.substringAfterLast('/')
        val named = languages.firstOrNull { language -> language.fileNames.any { Glob(it).matches(path) } }
        return when {
            named != null -> {
                named
            }

            '.' in name -> {
                val extension = name.substringAfterLast('.').lowercase()
                languages.firstOrNull { extension in it.extensions }
            }

            else -> {
                text()?.let { ofShebang(it.lineSequence().first(), languages) }
            }
        }
    }

    /**
     * The language among [languages] of the file at [path] relative to [root], as the other [of] decides. Of a file
     * without an extension, it reads only the first line, and a file that it cannot read has no language.
     */
    fun of(
        root: Path,
        path: String,
        languages: List<LanguageAdapter> = all
    ): LanguageAdapter? = of(path, languages) { head(root.resolve(path)) }

    private fun ofShebang(
        line: String,
        languages: List<LanguageAdapter>
    ): LanguageAdapter? {
        val words =
            line
                .takeIf { it.startsWith("#!") }
                ?.removePrefix("#!")
                ?.trim()
                ?.split(SPACE)
                .orEmpty()
        val command = words.firstOrNull()?.substringAfterLast('/')
        val program = if (command == ENV) words.drop(1).firstOrNull { !it.startsWith("-") && '=' !in it } else command
        val name = program?.substringAfterLast('/')?.replace(VERSION, "").orEmpty()
        return languages.firstOrNull { name.isNotEmpty() && name in it.interpreters }
    }

    private fun head(file: Path): String? =
        file.takeIf { Files.isRegularFile(it) }?.let {
            runCatching { Files.newInputStream(it).use { input -> String(input.readNBytes(MAX_SHEBANG_BYTES)) } }
                .getOrNull()
        }

    private const val ENV = "env"
    private const val MAX_SHEBANG_BYTES = 512
    private val SPACE = Regex("""\s+""")
    private val VERSION = Regex("""[\d.]+$""")
}

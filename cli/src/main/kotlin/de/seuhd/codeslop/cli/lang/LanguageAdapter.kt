package de.seuhd.codeslop.cli.lang

import de.seuhd.codeslop.cli.util.Glob
import java.nio.file.Files
import java.nio.file.Path
import java.util.ServiceLoader

/**
 * What the core needs from a programming language or a configuration file format: file names, extensions,
 * interpreters, test file patterns, and the syntax of comments and string literals. Each adapter is a service in
 * `META-INF/services`, so that adding a language does not change any other code.
 */
interface LanguageAdapter {
    /** The name of the language in the profiles, such as `kotlin`. */
    val id: String

    /** The names of the language and its commands, such as `Go` and `go test`, which no general rule may use. */
    val names: List<String> get() = listOf(id)

    /** The file extensions of the language, or none for a format that only [fileNames] name, such as newsyslog.conf. */
    val extensions: Set<String> get() = emptySet()

    /**
     * Globs that match files of the language regardless of extension, such as `Dockerfile`. A glob without `/` matches
     * a file name in any directory.
     */
    val fileNames: List<String> get() = emptyList()

    /** Patterns for test file paths relative to the repository root, or none when the language has no convention. */
    val testPatterns: List<Regex> get() = emptyList()

    /**
     * Whether the test scanner reads the test files of the language. Other checks use the [testPatterns] either way,
     * such as `check-messages`, which skips the messages in tests.
     */
    val scanned: Boolean get() = true

    /** A test file path that [testPatterns] match. The profile tests put each example at this path. */
    val exampleTestPath: String? get() = null
    val syntax: Syntax

    /**
     * The interpreters of the language, such as `python`, by which a shebang gives the language of a script without an
     * extension. A version at the end of the name, as in `python3.12`, is ignored.
     */
    val interpreters: List<String> get() = emptyList()

    /**
     * The languages whose tests run code in this language, such as shell for jq, since a script runs jq modules through
     * `jq`. The test scanner compares the text of such a test with the production code in both languages.
     */
    val testedThrough: Set<String> get() = emptySet()

    /**
     * Globs, relative to the repository root, for generated files and code from other projects, such as the files
     * under `build` in the root or a vendored package. The scanner skips them. A directory of the same name deeper in
     * the tree holds sources, such as a package.
     */
    val generated: List<String> get() = emptyList()

    /**
     * The reserved words, besides those common to every language, that do not start a call and end an operand, such
     * as `assert` and `and` in Python.
     */
    val reserved: Set<String> get() = emptySet()

    /**
     * The pattern of the head of a named function, such as `fun total` in Kotlin, with the name in the group `name`.
     * Null when no rule reads the functions of the language. [Functions] finds the body after the head.
     */
    val functions: Regex? get() = null

    /**
     * Patterns for the root-relative paths of the files that [file] loads by path when a test runs in [testDirectory],
     * such as `load helper` in bats. Go, Kotlin, and Swift do not load files by path.
     */
    fun loads(
        file: SourceFile,
        testDirectory: String
    ): List<Regex> = emptyList()

    /**
     * How one of the [interpreters] takes a program in its arguments, such as `awk '{ print $1 }'`. The shell lexer
     * uses it to find such programs in shell scripts. Null for a language without such a command.
     */
    val programs: ProgramArguments? get() = null
}

/**
 * The options of an interpreter command that the shell lexer reads to find the program among the arguments. A word with
 * one dash can group several one-letter options, such as `-ne` for perl, and its last letter can take its value from
 * the next word. A long option can take its value after `=`. `--` ends the options.
 */
data class ProgramArguments(
    /** The options whose value is a program, such as `-e` in perl. */
    val program: Set<String> = emptySet(),
    /** The options whose value is the program file, such as `-f` in awk, where `-` and `/dev/stdin` mean stdin. */
    val file: Set<String> = emptySet(),
    /** The other options with values and the number of values that each takes, such as 2 for `--arg` in jq. */
    val values: Map<String, Int> = emptyMap(),
    /** The options that take a value only in the same word, such as `-i.bak` in perl, never from the next word. */
    val attached: Set<String> = emptySet(),
    /** Whether the first argument that is not an option is the program, as in awk, or the program file, as in perl. */
    val first: Boolean = true
) {
    /** The programs among the arguments of a command: the indexes of their words, and whether stdin holds a program. */
    data class Found(
        val words: List<Int>,
        val stdin: Boolean
    )

    /**
     * The programs among [arguments], the words after the interpreter name in the source. Without a program or file
     * option, the first argument that is not an option is the program, or the program file when [first] is false.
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
 * The syntax of comments and string literals in a language. A [Syntax.CLike] language has line comments, such as `//`
 * or `#`, and block comments. [Syntax.Shell] has `#` comments and heredocs, and [Syntax.Yaml] has `#` comments and YAML
 * scalars.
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
         * Whether Lua long brackets, `[[ ]]` or `[==[ ]==]` with any number of `=`, delimit strings, and block comments
         * after a line comment marker, such as `--[=[ ]=]`.
         */
        val longBrackets: Boolean = false,
        /**
         * Whether a string literal can open with any number of `#` before its quotes and close with as many after
         * them, as Swift raw strings do, such as `##"a "# b"##`.
         */
        val rawHashes: Boolean = false,
        /** The file extensions in which a `<` where an expression starts opens a JSX element, such as `tsx`. */
        val jsx: Set<String> = emptySet(),
        /** Whether a string literal that forms a statement on its own is documentation, as a Python docstring is. */
        val docstrings: Boolean = false,
        /** Whether a statement that ends with `:` opens a block of the lines that are indented deeper, as in Python. */
        val indentedBlocks: Boolean = false,
        /** Whether a line comment opens only at the start of a line, after white space, as in a systemd unit. */
        val lineStartComments: Boolean = false,
        /** Whether a line comment that ends with an odd number of backslashes continues on the next line, as in jq. */
        val continuedComments: Boolean = false,
        /** Whether a backslash right before a line comment marker makes it text, as in newsyslog.conf. */
        val escapedComments: Boolean = false,
        /**
         * Whether `<<WORD` opens a heredoc, a string from the next line up to the line `WORD`, as in a Dockerfile.
         * `<<-WORD` allows tabs before the closing `WORD`, and quotes around `WORD` are ignored.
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
     * The shell: `#` comments, quotes, and heredocs. Command substitutions in a double-quoted string and in the body of
     * a heredoc with an unquoted delimiter, such as `<<EOF`, are code. A body ends at the line that is the delimiter,
     * after leading tabs for `<<-`, and the bodies of several heredocs on one line follow each other. The clause
     * patterns of a `case` statement do not run, and a command starts after each. A string or a heredoc can hold a
     * program in another language ([LanguageAdapter.programs]).
     */
    data object Shell : Syntax

    /**
     * YAML: a `#` at the start of a line or after white space opens a comment. A quote opens a scalar only where a
     * value starts, so the apostrophe in `don't` is text, and `''` in single quotes is one quote. A block scalar after
     * `|` or `>` holds the following lines that are indented deeper than its key or its `-`.
     */
    data object Yaml : Syntax
}

/** A form of string literal, such as `"..."` with escapes or a raw string in backticks. */
data class StringForm(
    val open: String,
    val close: String = open,
    val escapes: Boolean = true,
    val multiLine: Boolean = false,
    /** Whether the form is a string literal. A quoted identifier, such as a name in backticks, is not. */
    val literal: Boolean = true,
    /**
     * The opening marker and the closing bracket of an interpolation, such as `${` and `}`. The text inside an
     * interpolation is code, which can hold strings and comments of its own, and each part between is a literal.
     */
    val interpolation: Pair<String, String>? = null,
    /** The marker of an interpolated name without brackets, such as `$` in `"$x"`, or null. */
    val names: String? = null,
    /**
     * Whether the literal closes at the last [close] of a run of quotes, as a Kotlin raw string does. The quotes
     * before it belong to the content, such as the `"` in `"""a """"`.
     */
    val lastOfRun: Boolean = false,
    /**
     * The prefixes, in any letter case, one of which must come before [open], such as `f` and `rf` for Python
     * f-strings. A prefix opens the form only at the start of a word, so `if"a"` does not hold an f-string. The prefix
     * stays code, as do the letters before the quote of another form.
     */
    val prefixes: List<String> = emptyList(),
    /**
     * The interpolation prefix character, such as `$` in `$$"$x $${y}"` in Kotlin. A run of n of them before [open]
     * stays code, and each marker of [interpolation] and [names] then starts with n of them.
     */
    val interpolationPrefix: Char? = null,
    /**
     * Whether an interpolation is a replacement field of a format string, as in Python. A doubled bracket, `{{` or
     * `}}`, stands for itself, and a backslash does not escape a bracket. The code of a field ends at a conversion such
     * as `!r`, at the `=` of the debug form, or at the `:` of a format spec, whose fields are interpolations too.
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
     * The language among [languages] of the file at [path], found by [LanguageAdapter.fileNames] or else by extension.
     * A file with neither has the language of the interpreter in its shebang, such as `#!/bin/bash`. [text] returns the
     * text of the file or its start, and runs only in that case.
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
     * The language among [languages] of the file at [path] relative to [root], as the other [of] decides. For a file
     * without an extension, it reads only the first line, and a file that it cannot read has no language.
     */
    fun of(
        root: Path,
        path: String,
        languages: List<LanguageAdapter> = all
    ): LanguageAdapter? = of(path, languages) { head(root.resolve(path)) }

    /** The name of the program that the shebang [line] runs, such as `bash` for `#!/usr/bin/env -S bash -e`. */
    fun interpreter(line: String): String? {
        val words =
            line
                .takeIf { it.startsWith("#!") }
                ?.removePrefix("#!")
                ?.trim()
                ?.split(SPACE)
                .orEmpty()
        val command = words.firstOrNull()?.substringAfterLast('/')
        val program = if (command == ENV) words.drop(1).firstOrNull { !it.startsWith("-") && '=' !in it } else command
        return program?.substringAfterLast('/')?.replace(VERSION, "")?.takeIf { it.isNotEmpty() }
    }

    private fun ofShebang(
        line: String,
        languages: List<LanguageAdapter>
    ): LanguageAdapter? {
        val name = interpreter(line) ?: return null
        return languages.firstOrNull { name in it.interpreters }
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

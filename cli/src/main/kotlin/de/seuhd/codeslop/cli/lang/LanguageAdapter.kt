package de.seuhd.codeslop.cli.lang

import de.seuhd.codeslop.cli.util.Glob
import java.nio.file.Files
import java.nio.file.Path
import java.util.ServiceLoader

/**
 * What the core needs from a programming language or a configuration file format: file names, extensions,
 * interpreters, test file patterns, and the syntax of comments and string literals. A language with test files is a
 * class and a service in `META-INF/services`, and a language without test files is a row of [CommentLanguages], so
 * that adding a language does not change any other code.
 */
interface LanguageAdapter {
    /** The name of the language in the profiles, such as `kotlin`. */
    val id: String

    /** The names of the language and its commands, such as `Go` and `go test`, which no rule may use. */
    val names: List<String> get() = listOf(id)

    /** The file extensions of the language, or none for a format that only [fileNames] name, such as newsyslog.conf. */
    val extensions: Set<String>

    /**
     * Globs that match files of the language regardless of extension, such as `Dockerfile`. A glob without `/` matches
     * a file name in any directory.
     */
    val fileNames: List<String> get() = emptyList()

    /** Patterns for test file paths relative to the repository root, or none for a language that scan-tests skips. */
    val testPatterns: List<Regex> get() = emptyList()

    /** A test file path that [testPatterns] match. The profile tests put each example at this path. */
    val exampleTestPath: String? get() = null
    val syntax: Syntax

    /**
     * The interpreters of the language, such as `python`, by which a shebang gives the language of a script without an
     * extension. A version at the end of the name, as in `python3.12`, is ignored.
     */
    val interpreters: List<String> get() = emptyList()

    /** Whether the files hold source code: the language has test files or an interpreter, and a file format neither. */
    val sourceCode: Boolean get() = testPatterns.isNotEmpty() || interpreters.isNotEmpty()

    /**
     * The languages whose code the tests of this language run, such as jq for the shell, since a script runs jq modules
     * through `jq`. `scan-tests` compares the text of such a test with the production code in both languages.
     */
    val alsoRuns: Set<String> get() = emptySet()

    /**
     * Globs, relative to the repository root, for generated files and code from other projects, such as the files
     * under `build` in the root or a vendored package. `scan-tests` and the other checks skip them. A directory of
     * the same name deeper in the tree holds sources, such as a package.
     */
    val generated: List<String> get() = emptyList()

    /**
     * The reserved words, besides those common to every language, that do not start a call and end an operand, such
     * as `assert` and `and` in Python.
     */
    val reserved: Set<String> get() = emptySet()

    /** Whether type arguments stand in angle brackets, as in `Map<String, Int>`. */
    val typeArguments: Boolean get() = false

    /** The words after which a `<` starts type arguments if no blank follows it, or null when only names have them. */
    val typeArgumentWords: Set<String>? get() = null

    /**
     * The pattern of the head of a named function, such as `fun total` in Kotlin, with the name in the group `name`.
     * Null when no rule reads the functions of the language, and for the shell, whose functions [Functions] reads from
     * the syntax tree of shfmt. [Functions] finds the body after the head.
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
}

/**
 * The syntax of comments and string literals in a language. A [Syntax.CLike] language has line comments, such as `//`
 * or `#`, and block comments, and the shell is one of them. [Syntax.Yaml] has `#` comments and YAML scalars.
 */
sealed interface Syntax {
    data class CLike(
        val lineComments: List<String>,
        val blockComment: Pair<String, String>? = null,
        val nestedBlockComments: Boolean = false,
        val strings: List<StringForm> = emptyList(),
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
        /** Whether a line comment opens only at the start of a word, as `#` in the shell, but not in `$#` or `a#b`. */
        val wordComments: Boolean = false,
        /** Whether a backslash outside a string escapes the next character, as `\'` in the shell does. */
        val escapes: Boolean = false,
        /**
         * Whether `<<WORD` opens a heredoc, a string from the next line up to the line `WORD`, as in a Dockerfile and
         * the shell. `<<-WORD` allows tabs before the closing `WORD`, and quotes around `WORD` are ignored.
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

/** The registry of the language adapters: the services of `META-INF/services` and the rows of [CommentLanguages]. */
object Languages {
    val all: List<LanguageAdapter> by lazy {
        ServiceLoader.load(LanguageAdapter::class.java, LanguageAdapter::class.java.classLoader).toList() +
            CommentLanguages.all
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

    // External: https://github.com/apple-oss-distributions/xnu/blob/main/bsd/sys/imgact.h IMG_SHSIZE, the bytes that
    // the kernel of macOS reads for an interpreter line
    private const val MAX_SHEBANG_BYTES = 512
    private val SPACE = Regex("""\s+""")
    private val VERSION = Regex("""[\d.]+$""")
}

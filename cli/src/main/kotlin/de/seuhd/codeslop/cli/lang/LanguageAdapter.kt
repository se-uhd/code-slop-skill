package de.seuhd.codeslop.cli.lang

import java.util.ServiceLoader

/**
 * What the core needs from a programming language: the file extensions, the patterns of test files, and the syntax
 * of comments and string literals. Each adapter is a service in `META-INF/services`, so that a new language adds an
 * adapter and changes no other code.
 */
interface LanguageAdapter {
    /** The name of the language in the profiles, such as `kotlin`. */
    val id: String

    /** The names of the language and its commands, such as `Go` and `go test`, which no general rule may use. */
    val names: List<String> get() = listOf(id)
    val extensions: Set<String>

    /** The patterns of the paths of test files, relative to the root of a repository. */
    val testPatterns: List<Regex>

    /** A path of a test file that [testPatterns] match, where the test of the profiles puts each example. */
    val exampleTestPath: String? get() = null
    val syntax: Syntax
}

/**
 * The comments and string literals of a language. A [Syntax.CLike] language has `//` or `#` line comments and block
 * comments, and a [Syntax.Shell] language has `#` comments and heredocs.
 */
sealed interface Syntax {
    data class CLike(
        val lineComments: List<String>,
        val blockComment: Pair<String, String>?,
        val nestedBlockComments: Boolean,
        val strings: List<StringForm>,
        /** Whether a `/` where an expression starts opens a regular expression literal, as in JavaScript. */
        val regexLiterals: Boolean = false
    ) : Syntax

    data object Shell : Syntax
}

/** A form of string literal, such as `"..."` with escapes or a raw string in backticks. */
data class StringForm(
    val open: String,
    val close: String = open,
    val escapes: Boolean = true,
    val multiLine: Boolean = false,
    /** Whether the form is a string literal. A quoted identifier, such as a name in backticks, is none. */
    val literal: Boolean = true
)

/** The registry of the language adapters. */
object Languages {
    val all: List<LanguageAdapter> by lazy {
        ServiceLoader.load(LanguageAdapter::class.java, LanguageAdapter::class.java.classLoader).toList()
    }

    fun byId(id: String): LanguageAdapter? = all.firstOrNull { it.id == id }

    /** The language of [path] by its extension among [languages], or null. */
    fun of(
        path: String,
        languages: List<LanguageAdapter> = all
    ): LanguageAdapter? {
        val extension = path.substringAfterLast('/').substringAfterLast('.', "").lowercase()
        return languages.firstOrNull { extension in it.extensions }
    }
}

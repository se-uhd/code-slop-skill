package de.seuhd.codeslop.cli.lang

/**
 * The names that the imports of a source file bind, so that a rule matches the imported declaration under any alias.
 * Kotlin binds the last segment of an import or its alias, Go the package path under the last segment or its alias,
 * and TypeScript the module members under their local names. [resolve] replaces the first segment of a name.
 */
class Imports(
    tokens: Tokens
) {
    private val bindings = mutableMapOf<String, String>()
    private val namespaces = mutableSetOf<String>()

    /** The indexes of the tokens that belong to import statements. */
    val statements = mutableSetOf<Int>()

    /** The modules that the file imports by a path relative to its directory, such as `./fake-tmux.ts`. */
    val relative = mutableListOf<String>()

    init {
        when (tokens.file.language.id) {
            "kotlin" -> kotlin(tokens)
            "go" -> go(tokens)
            "typescript" -> typescript(tokens)
        }
    }

    /** The qualified name that [name] stands for, such as `java.lang.Thread.sleep` for `sleep` after its import. */
    fun resolve(name: String): String {
        val first = name.substringBefore('.')
        val rest = name.substring(first.length)
        return ((bindings[first] ?: first) + rest).replace(".Companion.", ".").removeSuffix(".Companion")
    }

    /** Whether a name with the first segment [name] is bound by an import. */
    fun binds(name: String): Boolean = name in bindings

    /** Whether [name] is a TypeScript namespace import, such as `vt` of `import * as vt from "vitest"`. */
    fun namespace(name: String): Boolean = name in namespaces

    private fun kotlin(tokens: Tokens) {
        tokens.indices
            .filter { tokens.isWord(it, "import") && (it == 0 || tokens.line(it - 1) != tokens.line(it)) }
            .forEach { kotlinImport(tokens, it) }
    }

    private fun kotlinImport(
        tokens: Tokens,
        index: Int
    ) {
        var end = index + 1
        val segments = mutableListOf<String>()
        while (tokens.getOrNull(end)?.kind == Token.Kind.WORD) {
            segments += tokens[end].text
            if (!tokens.isSymbol(end + 1, ".") || tokens.getOrNull(end + 2)?.kind != Token.Kind.WORD) break
            end += 2
        }
        val wildcard = tokens.isSymbol(end + 1, ".") && tokens.isSymbol(end + 2, "*")
        val alias = if (tokens.isWord(end + 1, "as")) tokens.getOrNull(end + 2)?.text else null
        statements += index..(if (wildcard || alias != null) end + 2 else end)
        if (segments.isNotEmpty() && !wildcard) bindings[alias ?: segments.last()] = segments.joinToString(".")
    }

    private fun go(tokens: Tokens) {
        for (index in tokens.indices.filter { tokens.isWord(it, "import") }) {
            val open = index + 1
            val grouped = tokens.isSymbol(open, "(")
            val single = if (tokens.getOrNull(open)?.kind == Token.Kind.STRING) open else open + 1
            val range = if (grouped) (open + 1) until tokens.partner(open) else open..minOf(single, tokens.size - 1)
            statements += index..(if (grouped) tokens.partner(open) else single)
            var alias: String? = null
            for (token in range.map { tokens[it] }) {
                if (token.kind == Token.Kind.STRING) {
                    val name = alias ?: token.text.substringAfterLast('/')
                    if (name != "_" && name != ".") bindings[name] = token.text
                    alias = null
                } else {
                    alias = token.text
                }
            }
        }
    }

    private fun typescript(tokens: Tokens) {
        for (index in tokens.indices.filter { tokens.isWord(it, "import") }) {
            var from = index + 1
            while (from < tokens.size && !tokens.isWord(from, "from") && tokens[from].kind != Token.Kind.STRING) {
                from = if (tokens.isSymbol(from, "{")) maxOf(tokens.partner(from), from) + 1 else from + 1
            }
            val module = if (tokens.isWord(from, "from")) tokens.getOrNull(from + 1) else null
            if (module?.kind == Token.Kind.STRING) {
                statements += index..(from + 1)
                if (module.text.startsWith("./") || module.text.startsWith("../")) relative += module.text
                bindTypeScript(tokens, index + 1 until from, module.text.removePrefix("node:"))
            }
        }
    }

    private fun bindTypeScript(
        tokens: Tokens,
        range: IntRange,
        module: String
    ) {
        var index = range.first
        while (index <= range.last) {
            val token = tokens[index]
            when {
                token.isSymbol("*") && tokens.isWord(index + 1, "as") -> {
                    bindings[tokens[index + 2].text] = module
                    namespaces += tokens[index + 2].text
                    index += 2
                }

                token.isSymbol("{") -> {
                    tokens.arguments(index).forEach { named(tokens, it, module) }
                    index = maxOf(tokens.partner(index), index)
                }

                token.kind == Token.Kind.WORD && token.text != "type" -> {
                    bindings[token.text] = "$module.default"
                }
            }
            index++
        }
    }

    private fun named(
        tokens: Tokens,
        specifier: IntRange,
        module: String
    ) {
        val words = specifier.map { tokens[it] }.filter { it.kind == Token.Kind.WORD }.map { it.text }
        val name = words.dropWhile { it == "type" && words.size > 1 && words[1] != "as" }
        val local = if (name.size >= 3 && name[1] == "as") name[2] else name.firstOrNull() ?: return
        bindings[local] = "$module.${name.first()}"
    }
}

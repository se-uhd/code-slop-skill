package de.seuhd.codeslop.cli.tests.detectors.go

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.ConfigKeys
import de.seuhd.codeslop.cli.lang.SourceFile

/**
 * Reads the build constraint of a Go file: the `//go:build` line in the comments before the package clause, or else its
 * `// +build` lines. A file is [exempt] when it needs a custom tag that the configuration names in
 * [ConfigKeys.BUILD_TAGS], such as a probe under `//go:build probe`. A platform or release tag, such as `linux` or
 * `go1.22`, can hold in some run.
 */
object GoBuild {
    private const val BUILD = "//go:build"
    private const val PLUS_BUILD = "// +build"

    private val OPERATING_SYSTEMS =
        setOf(
            "aix",
            "android",
            "darwin",
            "dragonfly",
            "freebsd",
            "hurd",
            "illumos",
            "ios",
            "js",
            "linux",
            "nacl",
            "netbsd",
            "openbsd",
            "plan9",
            "solaris",
            "wasip1",
            "windows",
            "zos"
        )
    private val ARCHITECTURES =
        setOf(
            "386",
            "amd64",
            "amd64p32",
            "arm",
            "armbe",
            "arm64",
            "arm64be",
            "loong64",
            "mips",
            "mipsle",
            "mips64",
            "mips64le",
            "mips64p32",
            "mips64p32le",
            "ppc",
            "ppc64",
            "ppc64le",
            "riscv",
            "riscv64",
            "s390",
            "s390x",
            "sparc",
            "sparc64",
            "wasm"
        )
    private val PLATFORM =
        buildSet {
            addAll(OPERATING_SYSTEMS)
            addAll(ARCHITECTURES)
            addAll(setOf("unix", "cgo", "gc", "gccgo"))
        }
    private val RELEASE = Regex("""^go1\.\d+$""")

    /** Whether plain `go test` never builds [file], while a run with some of the exempt tags of [config] does. */
    fun exempt(
        file: SourceFile,
        config: Config
    ): Boolean {
        val tags = config.strings(ConfigKeys.BUILD_TAGS).orEmpty()
        return constraint(file)?.let { neverHolds(it) && !neverHolds(it, tags) } == true
    }

    /** The constraint of [file] as an expression, or null when the file has none or it does not parse. */
    fun constraint(file: SourceFile): Expression? {
        val header =
            file.tokens
                .getOrNull(0)
                ?.takeIf { it.isWord("package") }
                ?.start ?: return null
        val comments = file.comments.filter { it.start < header }.map { file.text.substring(it.range).trimEnd() }
        val build = comments.filter { it.startsWith("$BUILD ") || it.startsWith("$BUILD\t") }
        val plus = comments.filter { it.startsWith("$PLUS_BUILD ") }
        return when {
            build.isNotEmpty() -> all(build.map { Parser(it.removePrefix(BUILD)).parse() })
            plus.isNotEmpty() -> all(plus.map { plusBuild(it.removePrefix(PLUS_BUILD)) })
            else -> null
        }
    }

    private fun all(expressions: List<Expression?>): Expression? =
        if (expressions.any { it == null }) null else expressions.filterNotNull().reduce(Expression::And)

    private fun plusBuild(line: String): Expression? {
        val options =
            line.trim().split(Regex("""\s+""")).filter { it.isNotEmpty() }.map { option ->
                all(
                    option.split(',').map { term ->
                        val tag = term.removePrefix("!")
                        when {
                            !TAG.matches(tag) -> null
                            term.startsWith("!") -> Expression.Not(Expression.Tag(tag))
                            else -> Expression.Tag(tag)
                        }
                    }
                )
            }
        val valid = options.isNotEmpty() && options.none { it == null }
        return if (valid) options.filterNotNull().reduce(Expression::Or) else null
    }

    /**
     * Whether [expression] is false for every combination of the platform tags, the release tags, and the [custom]
     * tags, with all other tags unset. It splits the cases one tag at a time and stops at the first one that holds.
     */
    fun neverHolds(
        expression: Expression,
        custom: List<String> = emptyList()
    ): Boolean = !holdsFor(expression, expression.tags().filter { settable(it) || it in custom }.distinct(), emptySet())

    private fun holdsFor(
        expression: Expression,
        free: List<String>,
        set: Set<String>
    ): Boolean =
        if (free.isEmpty()) {
            expression.holds(set)
        } else {
            holdsFor(expression, free.drop(1), set + free.first()) || holdsFor(expression, free.drop(1), set)
        }

    private fun settable(tag: String): Boolean =
        tag in PLATFORM || RELEASE.matches(tag) || tag.startsWith("goexperiment.")

    private val TAG = Regex("""^[A-Za-z0-9_.]+$""")

    /** A build constraint: a tag, or `!`, `&&`, or `||` of constraints. */
    sealed interface Expression {
        fun holds(set: Set<String>): Boolean

        fun tags(): List<String>

        data class Tag(
            private val name: String
        ) : Expression {
            override fun holds(set: Set<String>): Boolean = name in set

            override fun tags(): List<String> = listOf(name)
        }

        data class Not(
            private val operand: Expression
        ) : Expression {
            override fun holds(set: Set<String>): Boolean = !operand.holds(set)

            override fun tags(): List<String> = operand.tags()
        }

        data class And(
            private val left: Expression,
            private val right: Expression
        ) : Expression {
            override fun holds(set: Set<String>): Boolean = left.holds(set) && right.holds(set)

            override fun tags(): List<String> = left.tags() + right.tags()
        }

        data class Or(
            private val left: Expression,
            private val right: Expression
        ) : Expression {
            override fun holds(set: Set<String>): Boolean = left.holds(set) || right.holds(set)

            override fun tags(): List<String> = left.tags() + right.tags()
        }
    }

    private class Parser(
        text: String
    ) {
        private val tokens = Regex("""&&|\|\||[!()]|[A-Za-z0-9_.]+|\S""").findAll(text).map { it.value }.toList()
        private var position = 0

        fun parse(): Expression? = runCatching { or().takeIf { position == tokens.size } }.getOrNull()

        private fun or(): Expression {
            var left = and()
            while (peek() == "||") {
                position++
                left = Expression.Or(left, and())
            }
            return left
        }

        private fun and(): Expression {
            var left = not()
            while (peek() == "&&") {
                position++
                left = Expression.And(left, not())
            }
            return left
        }

        private fun not(): Expression =
            when (val token = tokens.getOrNull(position++)) {
                "!" -> Expression.Not(not())
                "(" -> or().also { require(tokens.getOrNull(position++) == ")") }
                null -> error("the constraint ends early")
                else -> Expression.Tag(token.also { require(TAG.matches(it)) })
            }

        private fun peek(): String? = tokens.getOrNull(position)
    }
}

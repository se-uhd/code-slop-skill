package de.seuhd.codeslop.cli.mutation.shell

import de.seuhd.codeslop.cli.lang.SourceFile

/** A mutant of the shell sampler: its [operator], and the [replacement] of the text from [start] to [end] of a file. */
data class Mutation(
    val operator: String,
    val start: Int,
    private val end: Int,
    private val replacement: String
) {
    /** The text of the file with the mutation. */
    fun apply(text: String): String = text.replaceRange(start, end, replacement)
}

/** The operators of the shell sampler for one language, which change only the code of a file, never its text. */
fun interface Operators {
    fun mutations(file: SourceFile): List<Mutation>
}

/**
 * The operators of the shell sampler by the language of the code: the shell and jq. A program of another language in a
 * shell script gets the operators of its language, or none, such as an awk program.
 */
object SamplerOperators {
    private val byLanguage = mapOf("shell" to ShellOperators, "jq" to JqOperators)

    /** The languages whose files the sampler mutates. */
    val languages: Set<String> = byLanguage.keys

    /** The mutations of [file] and of the programs in it, in the order of their offsets. */
    fun of(file: SourceFile): List<Mutation> =
        (listOf(file) + file.programs)
            .flatMap { byLanguage[it.language.id]?.mutations(it).orEmpty() }
            .sortedBy { it.start }
}

/**
 * The operators of the shell, which change the code outside the strings, the comments, and the programs of other
 * languages. `nz` swaps `-n` and `-z` after `[` or `[[`. `guard` turns `|| cmd` into `|| : cmd` for a command other
 * than `true` and outside `[[ ]]` and `(( ))`, and an assignment is no command for it. `ret` turns `return 1` into
 * `return 0`, and `eq` swaps `-eq` and `-ne`.
 */
object ShellOperators : Operators {
    private val nz = Regex("""\[\[?[ \t]+-([nz])[ \t]""")
    private val guard = Regex("""\|\|\s+([A-Za-z_][\w-]*+)(?!\+?=)""")
    private val ret = Regex("""\breturn[ \t]+(1)\b""")
    private val eq = Regex("""[ \t]-(eq|ne)[ \t]""")

    override fun mutations(file: SourceFile): List<Mutation> {
        val code = file.code
        val tests = Brackets.of(code)
        return buildList {
            nz.findAll(code).forEach { add(swap("nz", it, "n", "z")) }
            guard
                .findAll(code)
                .filter { it.groupValues[1] != "true" && tests.none { range -> it.range.first in range } }
                .forEach { add(Mutation("guard", it.range(1).first, it.range(1).first, ": ")) }
            ret.findAll(code).forEach { add(Mutation("ret", it.range(1).first, it.range(1).last + 1, "0")) }
            eq.findAll(code).forEach { add(swap("eq", it, "eq", "ne")) }
        }
    }

    private fun swap(
        operator: String,
        match: MatchResult,
        one: String,
        other: String
    ): Mutation {
        val range = match.range(1)
        return Mutation(operator, range.first, range.last + 1, if (match.groupValues[1] == one) other else one)
    }
}

private fun MatchResult.range(group: Int): IntRange = checkNotNull(groups[group]).range

private object Brackets {
    fun of(code: String): List<IntRange> {
        val ranges = mutableListOf<IntRange>()
        var i = 0
        while (i < code.length - 1) {
            val end =
                when {
                    code.startsWith("[[", i) -> code.indexOf("]]", i + 2).let { if (it < 0) code.length else it + 2 }
                    code.startsWith("((", i) -> arithmetic(code, i)
                    else -> -1
                }
            if (end > i) ranges += i until end
            i = if (end > i) end else i + 1
        }
        return ranges
    }

    private fun arithmetic(
        code: String,
        open: Int
    ): Int {
        var depth = 0
        var i = open
        while (i < code.length) {
            when (code[i]) {
                '(' -> depth++
                ')' -> if (--depth == 0) return i + 1
            }
            i++
        }
        return code.length
    }
}

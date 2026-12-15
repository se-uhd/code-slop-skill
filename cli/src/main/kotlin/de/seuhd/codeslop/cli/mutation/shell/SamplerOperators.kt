package de.seuhd.codeslop.cli.mutation.shell

import de.seuhd.codeslop.cli.lang.SourceFile

/** A mutation of the shell sampler: its [operator] and the [replacement] for the text from [start] to [end]. */
data class Mutation(
    val operator: String,
    val start: Int,
    private val end: Int,
    private val replacement: String
) {
    /** [text] with the mutation applied. */
    fun apply(text: String): String = text.replaceRange(start, end, replacement)
}

/** The operators of the shell sampler for one language, which change only the code of a file, never its text. */
fun interface Operators {
    fun mutations(file: SourceFile): List<Mutation>
}

/**
 * The operators of the shell sampler for each language: the shell and jq. A program in another language inside a shell
 * script gets the operators of its language, or none for a language such as awk.
 */
object SamplerOperators {
    private val byLanguage = mapOf("shell" to ShellOperators, "jq" to JqOperators)

    /** The languages of the files that the sampler mutates. */
    val languages: Set<String> = byLanguage.keys

    /** The mutations of [file] and of the programs in it, sorted by offset. */
    fun of(file: SourceFile): List<Mutation> =
        (listOf(file) + file.programs)
            .flatMap { byLanguage[it.language.id]?.mutations(it).orEmpty() }
            .sortedBy { it.start }
}

/**
 * The shell operators, which change the code outside strings, comments, and programs in other languages. `nz` swaps
 * `-n` and `-z` after `[` or `[[`. `guard` turns `|| cmd` into `|| : cmd` outside `[[ ]]` and `(( ))`, unless `cmd` is
 * `true` or an assignment. `ret` turns `return 1` into `return 0`, and `eq` swaps `-eq` and `-ne`.
 */
object ShellOperators : Operators {
    private val nz = Regex("""\[\[?[ \t]+-([nz])[ \t]""")
    private val guard = Regex("""\|\|\s+([A-Za-z_][\w-]*+)(?!\+?=)""")
    private val ret = Regex("""\breturn[ \t]+(1)\b""")
    private val eq = Regex("""[ \t]-(eq|ne)[ \t]""")

    override fun mutations(file: SourceFile): List<Mutation> {
        val code = file.code
        val tests = Brackets.of(file)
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
    private val test = Regex("""\[\[[\s\S]*?(?:]]|\z)""")
    private val arithmetic = Regex("""\(\(""")

    fun of(file: SourceFile): List<IntRange> =
        test.findAll(file.code).map { it.range }.toList() +
            arithmetic.findAll(file.code).map { match ->
                val close = file.closing(match.range.first)
                match.range.first..(if (close == -1) file.code.length else close)
            }
}

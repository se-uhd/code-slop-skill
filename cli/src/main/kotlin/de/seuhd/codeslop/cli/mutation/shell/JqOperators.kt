package de.seuhd.codeslop.cli.mutation.shell

import de.seuhd.codeslop.cli.lang.SourceFile

/**
 * The jq operators, which change the code of a jq module or of a jq program in a shell script. `boundary` swaps `<` and
 * `<=`, and `>` and `>=`. `and` replaces `or` with `and`. `select` replaces a `select(...)` with `.`, and `alternative`
 * deletes a `// x` up to the end of its operand. `unique` replaces `unique_by(...)` with `unique`. `limit` adds 1 to a
 * number that bounds a slice or a `range`. `anchor` deletes `\A` or `\z` from a pattern in a string.
 */
object JqOperators : Operators {
    private val comparison = Regex("""<=|>=|<|>""")
    private val or = Regex("""(?<![\w.$@])or\b(?!\s*:)""")
    private val select = Regex("""(?<![\w.$@])select\s*\(""")
    private val alternative = Regex("""(?<!\?)//(?!=)""")
    private val uniqueBy = Regex("""(?<![\w.$@])unique_by\s*\(""")
    private val slice = Regex("""\[\s*(-?\d+)?\s*:\s*(-?\d+)?\s*]""")
    private val rangeCall = Regex("""(?<![\w.$@])range\s*\(""")
    private val number = Regex("""^\s*(-?\d+)\s*$""")
    private val anchor = Regex("""\\\\[Az]""")
    private val ends = Regex("""(?<![\w.$@])(?:then|else|elif|end|as)\b""")

    override fun mutations(file: SourceFile): List<Mutation> {
        val code = file.code
        return buildList {
            comparison.findAll(code).forEach {
                add(Mutation("boundary", it.range.first, it.range.last + 1, SWAP.getValue(it.value)))
            }
            or.findAll(code).forEach { add(Mutation("and", it.range.first, it.range.last + 1, "and")) }
            calls(file, select).forEach { (start, end) -> add(Mutation("select", start, end, ".")) }
            alternative.findAll(code).forEach { match -> operand(code, match)?.let { add(it) } }
            calls(file, uniqueBy).forEach { (start, end) -> add(Mutation("unique", start, end, "unique")) }
            addAll(limits(file))
            file.strings.forEach { span ->
                anchor.findAll(file.text.substring(span.range)).forEach {
                    add(Mutation("anchor", span.start + it.range.first, span.start + it.range.last + 1, ""))
                }
            }
        }
    }

    private fun calls(
        file: SourceFile,
        name: Regex
    ): List<Pair<Int, Int>> =
        name
            .findAll(file.code)
            .mapNotNull { match ->
                file.closing(match.range.last).takeIf { it != NONE }?.let { match.range.first to it + 1 }
            }.toList()

    private fun operand(
        code: String,
        match: MatchResult
    ): Mutation? {
        var start = match.range.first
        while (start > 0 && code[start - 1] in " \t") start--
        var depth = 0
        var i = match.range.last + 1
        while (i < code.length && !(depth == 0 && stops(code, i))) {
            when (code[i]) {
                '(', '[', '{' -> depth++
                ')', ']', '}' -> depth--
            }
            i++
        }
        var end = i
        while (code[end - 1].isWhitespace()) end--
        return Mutation("alternative", start, end, "").takeIf { end > match.range.last + 1 }
    }

    private fun stops(
        code: String,
        at: Int
    ): Boolean = code[at] in "|,;)]}" || code.startsWith("//", at) || ends.matchesAt(code, at)

    private fun limits(file: SourceFile): List<Mutation> {
        val code = file.code
        val slices =
            slice.findAll(code).flatMap { match ->
                listOfNotNull(match.groups[1], match.groups[2]).map { plusOne(it.value, it.range) }
            }
        val ranges =
            rangeCall.findAll(code).flatMap { match ->
                val open = match.range.last
                val close = file.closing(open)
                if (close == NONE) emptyList() else arguments(code, open + 1, close)
            }
        return (slices + ranges).toList()
    }

    private fun arguments(
        code: String,
        from: Int,
        to: Int
    ): List<Mutation> {
        val found = mutableListOf<Mutation>()
        var start = from
        var depth = 0
        for (i in from..to) {
            val c = if (i < to) code[i] else ';'
            when (c) {
                '(', '[', '{' -> {
                    depth++
                }

                ')', ']', '}' -> {
                    depth--
                }

                ';' -> {
                    if (depth == 0) {
                        number.find(code.substring(start, i))?.groups?.get(1)?.let {
                            found += plusOne(it.value, (start + it.range.first)..(start + it.range.last))
                        }
                        start = i + 1
                    }
                }
            }
        }
        return found
    }

    private fun plusOne(
        value: String,
        range: IntRange
    ): Mutation = Mutation("limit", range.first, range.last + 1, (value.toLong() + 1).toString())

    private const val NONE = -1
    private val SWAP = mapOf("<=" to "<", "<" to "<=", ">=" to ">", ">" to ">=")
}

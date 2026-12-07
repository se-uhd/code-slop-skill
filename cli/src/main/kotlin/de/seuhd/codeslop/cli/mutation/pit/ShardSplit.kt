package de.seuhd.codeslop.cli.mutation.pit

import de.seuhd.codeslop.cli.mutation.Mutant
import de.seuhd.codeslop.cli.mutation.MutantStatus
import de.seuhd.codeslop.cli.mutation.MutationReport

/** The shard [index] of [count] shards of a group of classes, counted from 1, as in `--shard 2/3`. */
data class Shard(
    val index: Int,
    val count: Int
) {
    companion object {
        private val FORM = Regex("""(\d{1,3})/(\d{1,3})""")

        /** The shard that [text] names, such as `2/3`, or null when it names none. */
        fun parse(text: String): Shard? =
            FORM.matchEntire(text)?.destructured?.let { (index, count) ->
                Shard(index.toInt(), count.toInt()).takeIf { it.index in 1..it.count }
            }
    }
}

/**
 * Splits the top-level classes of the build [main] into shards of about the same cost for PIT (ADR 011). A class costs
 * the tests that its mutants ran in [report], plus [TIMED_OUT_COST] for each mutant that timed out. A class without a
 * mutant there costs its bytes, times the cost of a byte of the classes with mutants. The split is deterministic: each
 * class, by falling cost and then by name, goes to the shard with the lowest cost and then the lowest number.
 */
class ShardSplit(
    private val main: ClassIndex,
    report: MutationReport?
) {
    private val measured: Map<String, Long> =
        report
            ?.mutants
            .orEmpty()
            .flatMap { mutant -> main.topLevelsOf(mutant).map { it to cost(mutant) } }
            .groupBy({ it.first }, { it.second })
            .mapValues { (_, costs) -> costs.sum() }

    private val costOfByte: Double =
        measured.keys
            .sumOf(::bytes)
            .takeIf { it > 0 }
            ?.let { measured.values.sum().toDouble() / it } ?: 1.0

    /** The cost of the top-level class [topLevel]. */
    fun cost(topLevel: String): Double = measured[topLevel]?.toDouble() ?: (bytes(topLevel) * costOfByte)

    /** The classes among [classes] whose top-level class falls into [shard], in their order. */
    fun classesOf(
        classes: List<String>,
        shard: Shard
    ): List<String> {
        val mine = split(classes.map { it.substringBefore('$') }.toSet(), shard.count)[shard.index - 1].toSet()
        return classes.filter { it.substringBefore('$') in mine }
    }

    /** The top-level classes [topLevels] in [count] shards of about the same cost. */
    fun split(
        topLevels: Set<String>,
        count: Int
    ): List<List<String>> {
        val costs = topLevels.associateWith(::cost)
        val shards = List(count) { mutableListOf<String>() }
        val loads = DoubleArray(count)
        topLevels.sortedWith(compareByDescending<String> { costs.getValue(it) }.thenBy { it }).forEach { topLevel ->
            val lightest = loads.indices.minWith(compareBy<Int> { loads[it] }.thenBy { it })
            shards[lightest] += topLevel
            loads[lightest] += costs.getValue(topLevel)
        }
        return shards
    }

    private fun bytes(topLevel: String): Long = main.within(topLevel).sumOf { it.size.toLong() }

    private fun cost(mutant: Mutant): Long =
        mutant.testsRun.toLong() + if (mutant.status == MutantStatus.TIMED_OUT) TIMED_OUT_COST else 0L

    companion object {
        /**
         * The cost of a mutant that timed out, in tests run. A fit of the jobs of the night run 47734587603 and of #69
         * gives about 20 seconds for such a mutant and 0.085 seconds for a test run (ADR 011).
         */
        const val TIMED_OUT_COST = 234L
    }
}

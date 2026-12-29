package de.seuhd.codeslop.cli.tests

/**
 * The thresholds of the build file at [path] in the base of a change ([before]) and after it ([after]), each as the
 * values of its key path in text order ([KeyPaths]). A version of the file that does not exist has no threshold.
 */
class Thresholds(
    val path: String,
    private val before: Map<String, List<Double>>,
    private val after: Map<String, List<Double>>
) {
    /** A threshold that the change lowers from [from] to [to], or removes when [to] is null. */
    data class Lowered(
        val key: String,
        val from: Double,
        val to: Double?,
        private val occurrence: Int?
    ) {
        /** The [key], with its occurrence in the base when the file sets the key several times. */
        val name: String get() = if (occurrence == null) key else "$key ($occurrence)"
    }

    /** The thresholds that the change lowers or removes. */
    val lowered: List<Lowered>
        get() =
            before.flatMap { [key, old] ->
                lowered(old, after[key].orEmpty()).map { [index, to] ->
                    Lowered(key, old[index], to, (index + 1).takeIf { old.size > 1 })
                }
            }

    /** Whether the change gives [key] a value of at least [value] here, which the base did not hold. */
    fun gains(
        key: String,
        value: Double
    ): Boolean = after[key].orEmpty().any { it >= value } && before[key].orEmpty().none { it >= value }

    // ADR-034 an equal number of values compares by position. A different number moves the positions, so each old value
    // then takes a new value that is not lower, from the largest down, as long as one is left
    private fun lowered(
        old: List<Double>,
        new: List<Double>
    ): List<Pair<Int, Double?>> {
        if (old.size == new.size) return old.indices.filter { new[it] < old[it] }.map { it to new[it] }
        val left = ArrayDeque(new.sortedDescending())
        val unmatched =
            old.indices.sortedByDescending { old[it] }.filter { index ->
                val matched = left.firstOrNull()?.let { it >= old[index] } == true
                if (matched) left.removeFirst()
                !matched
            }
        return unmatched.map { it to left.removeFirstOrNull() }.sortedBy { it.first }
    }
}

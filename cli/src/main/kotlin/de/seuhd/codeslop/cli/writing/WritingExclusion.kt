package de.seuhd.codeslop.cli.writing

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.util.Glob

/**
 * An entry of `[writing] exclude`: the glob [path] of vendored or generated text, which keeps its wording, and the
 * [reason] why. Inside a file, a comment stays the only exemption.
 */
data class WritingExclusion(
    val path: String,
    val reason: String
) {
    private val glob = Glob(path)

    fun matches(file: String): Boolean = glob.matches(file)

    companion object {
        private const val MIN_REASON_WORDS = 2

        /** The entries of `[writing] exclude` in [table] with a path and a reason of at least two words. */
        fun of(table: Config): List<WritingExclusion> = entries(table).mapNotNull(::exclusion)

        /** The problems of `[writing] exclude` in [table]: each entry without a path or a reason of two words. */
        fun problems(table: Config): List<String> =
            entries(table).filter { exclusion(it) == null }.map {
                "[writing] exclude lists $it, which needs the form { path = \"<glob>\", reason = \"<reason>\" } " +
                    "with a reason of at least two words."
            }

        private fun entries(table: Config): List<Any?> = (table.value("exclude") as? List<*>).orEmpty()

        private fun exclusion(entry: Any?): WritingExclusion? {
            val map = entry as? Map<*, *>
            val path = (map?.get("path") as? String)?.trim().orEmpty()
            val reason = (map?.get("reason") as? String)?.trim().orEmpty()
            val words = reason.split(Regex("""\s+""")).count { it.isNotEmpty() }
            return if (path.isNotEmpty() && words >= MIN_REASON_WORDS) WritingExclusion(path, reason) else null
        }
    }
}

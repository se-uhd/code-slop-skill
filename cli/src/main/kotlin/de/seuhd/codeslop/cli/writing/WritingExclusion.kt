package de.seuhd.codeslop.cli.writing

import de.seuhd.codeslop.cli.config.Config

/**
 * An entry of `[writing] exclude`: a glob [path] that matches vendored or generated text, which keeps its wording, and
 * the [reason] for leaving the text out. Inside a file, only an exemption comment exempts text.
 */
data class WritingExclusion(
    val path: String,
    val reason: String
) {
    companion object {
        private const val MIN_REASON_WORDS = 2
        private val WORD = Regex("""\S+""")

        /** The entries of `[writing] exclude` in [table] with a path and a reason of at least two words. */
        fun of(table: Config): List<WritingExclusion> = entries(table).mapNotNull(::exclusion)

        /** A problem for each entry of `[writing] exclude` in [table] that lacks a path or a reason of two words. */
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
            val words = WORD.findAll(reason).count()
            return if (path.isNotEmpty() && words >= MIN_REASON_WORDS) WritingExclusion(path, reason) else null
        }
    }
}

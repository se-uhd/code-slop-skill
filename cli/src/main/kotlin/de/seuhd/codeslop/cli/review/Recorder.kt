package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.config.Config
import java.nio.file.Path
import java.time.Clock

/**
 * The command `review-record` (ADR 016): It writes the record of a review from its report and the witness of its
 * subagents ([RecordWriter]). The repository at [root] needs `[review] required = true` in the configuration of
 * HEAD, since a record serves only the check of a push.
 */
class Recorder(
    private val root: Path,
    private val env: Map<String, String> = System.getenv(),
    private val clock: Clock = Clock.systemUTC()
) {
    private val trees = Trees(root)
    private val store = RecordStore(trees)

    /** The outcome of `review-record`: the ID of the new record, or none, and the reasons. */
    data class Outcome(
        val id: String?,
        val result: CheckResult
    )

    /** Writes the record of [review], or names why it cannot. */
    fun record(review: RecordWriter.Review): Outcome {
        val limits = ReviewConfig(Config.committed(root))
        if (!limits.required) return Outcome(null, CheckResult(notes = listOf(NOT_REQUIRED)))
        return RecordWriter(trees, store, limits, env, clock).write(review)
    }

    private companion object {
        const val NOT_REQUIRED =
            "The configuration of HEAD has no [review] required = true, so the push needs no review record, and none " +
                "was written."
    }
}

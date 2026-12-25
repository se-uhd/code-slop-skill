package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.check.SuppressionComment
import de.seuhd.codeslop.cli.check.row
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.Syntax
import java.nio.file.Path

/**
 * The example suppression comment that a scan with errors prints, in the form that the repository requires: after
 * the text that `[suppressions] after` requires, as in `// ADR-NNN code-slop: allow overcoupled-test <reason>`.
 */
class SuppressionExample(
    config: Config
) {
    private val suppressionComment = SuppressionComment.from(config, emptySet())

    /**
     * The rows for [errors], with paths relative to [root], per comment marker. One shows a suppression comment
     * for the first error of a rule other than [Scanner.SUPPRESSION_COMMENT]. Another shows the correct form of a
     * suppression comment after an error of [Scanner.SUPPRESSION_COMMENT].
     */
    fun lines(
        root: Path,
        errors: List<ScanIssue>
    ): List<String> =
        errors.groupBy { marker(root, it.path) }.flatMap { [marker, issues] ->
            val rule = issues.firstOrNull { it.rule != Scanner.SUPPRESSION_COMMENT }?.rule
            listOfNotNull(
                rule?.let {
                    "If a finding is justified, write `$marker ${directive(it)}` on its line or on the line above. " +
                        "On the line above, the reason can continue on two more lines of the same comment."
                },
                (
                    "Correct each suppression comment that a row of the scan names to the form " +
                        "`$marker ${directive()}`, with a rule ID of the rule sets and a reason. Delete the comment " +
                        "if it does not cover a finding."
                ).takeIf { issues.any { it.rule == Scanner.SUPPRESSION_COMMENT } }
            ).map { row(EXAMPLE, it) }
        }

    /**
     * The suppression comment for [rule] without its comment marker, such as
     * `ADR-NNN code-slop: allow fixed-wait <reason>`.
     */
    fun directive(rule: String = "<rule ID>"): String = suppressionComment.directive(rule)

    private fun marker(
        root: Path,
        path: String
    ): String = (Languages.of(root, path)?.syntax as? Syntax.CLike)?.lineComments?.firstOrNull() ?: "#"

    private companion object {
        const val EXAMPLE = "suppression-comment-example"
    }
}

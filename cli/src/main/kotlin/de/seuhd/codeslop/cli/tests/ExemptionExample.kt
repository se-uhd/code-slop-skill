package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.check.ExemptionComment
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.Syntax
import java.nio.file.Path

/**
 * The example of an exemption comment that a scan with errors shows, in the comment form of the repository: after the
 * text that `[exemptions] after` requires, such as `// ADR-NNN code-slop: allow checks-calls-not-outcome <reason>`.
 */
class ExemptionExample(
    config: Config
) {
    private val exemptionComment = ExemptionComment.from(config, emptySet())

    /**
     * The lines for the files of [errors] relative to [root], per comment marker. One shows an exemption comment for
     * the rule of the first error that is no [Scanner.EXEMPTION_COMMENT], and one the form of an exemption comment
     * after such an error.
     */
    fun lines(
        root: Path,
        errors: List<ScanFinding>
    ): List<String> =
        errors.groupBy { marker(root, it.path) }.flatMap { (marker, findings) ->
            val rule = findings.firstOrNull { it.rule != Scanner.EXEMPTION_COMMENT }?.rule
            listOfNotNull(
                rule?.let {
                    "Where a case is justified, write `$marker ${directive(it)}` on its line or on the line above. " +
                        "On the line above, the reason can continue on two more lines of the same comment."
                },
                (
                    "Correct each exemption comment of an exemption-comment error to the form " +
                        "`$marker ${directive()}`, with the key of a rule of the catalog in place of <key> and a " +
                        "reason of at least two words, or delete it when it covers no finding."
                ).takeIf { findings.any { it.rule == Scanner.EXEMPTION_COMMENT } }
            )
        }

    /**
     * The exemption comment for [rule] without its comment marker, such as
     * `ADR-NNN code-slop: allow fixed-sleep <reason>`.
     */
    fun directive(rule: String = "<key>"): String = exemptionComment.directive(rule)

    private fun marker(
        root: Path,
        path: String
    ): String = (Languages.of(root, path)?.syntax as? Syntax.CLike)?.lineComments?.firstOrNull() ?: "#"
}

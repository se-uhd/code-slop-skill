package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.check.ExemptionComment
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.Syntax
import java.nio.file.Path

/**
 * The example exemption comment that a scan with errors prints, in the form that the repository requires: after the
 * text that `[exemptions] after` requires, as in `// ADR-NNN code-slop: allow checks-calls-not-outcome <reason>`.
 */
class ExemptionExample(
    config: Config
) {
    private val exemptionComment = ExemptionComment.from(config, emptySet())

    /**
     * The notes for [errors], with paths relative to [root], per comment marker. One shows an exemption comment
     * for the first error of a rule other than [Scanner.EXEMPTION_COMMENT]. Another shows the correct form of an
     * exemption comment after an error of [Scanner.EXEMPTION_COMMENT].
     */
    fun lines(
        root: Path,
        errors: List<ScanFinding>
    ): List<String> =
        errors.groupBy { marker(root, it.path) }.flatMap { (marker, findings) ->
            val rule = findings.firstOrNull { it.rule != Scanner.EXEMPTION_COMMENT }?.rule
            listOfNotNull(
                rule?.let {
                    "If a finding is justified, write `$marker ${directive(it)}` on its line or on the line above. " +
                        "On the line above, the reason can continue on two more lines of the same comment."
                },
                (
                    "Correct each exemption comment with an exemption-comment error to the form " +
                        "`$marker ${directive()}`, with a rule key from the catalog in place of <key> and a reason " +
                        "of at least two words. Delete the comment if it does not cover a finding."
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

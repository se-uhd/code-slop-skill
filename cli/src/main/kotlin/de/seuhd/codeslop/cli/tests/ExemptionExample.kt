package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.check.ExemptionComment
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.Syntax

/**
 * The example of an exemption comment that a scan with errors shows, in the comment form of the repository: after the
 * text that `[exemptions] after` requires, such as `// ADR-NNN code-slop: allow I2 <reason>`.
 */
class ExemptionExample(
    config: Config
) {
    private val exemptionComment = ExemptionComment.from(config, emptySet())

    /** One line per comment marker of the files of [errors], each with the rule of its first error. */
    fun lines(errors: List<ScanFinding>): List<String> =
        errors.groupBy { marker(it.path) }.map { (marker, findings) ->
            "Where a case is justified, write `$marker ${directive(findings.first().rule)}` on its line or on the " +
                "line above."
        }

    /** The exemption comment for [rule] without the comment marker, such as `ADR-NNN code-slop: allow I5 <reason>`. */
    fun directive(rule: String = "<ID>"): String = exemptionComment.directive(rule)

    private fun marker(path: String): String =
        (Languages.of(path)?.syntax as? Syntax.CLike)?.lineComments?.firstOrNull() ?: "#"
}

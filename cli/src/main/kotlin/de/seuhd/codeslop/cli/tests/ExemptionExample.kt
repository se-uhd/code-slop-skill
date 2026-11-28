package de.seuhd.codeslop.cli.tests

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
    private val prefix =
        config
            .strings("exemptions.after")
            .orEmpty()
            .firstOrNull()
            ?.let(::example)
            .orEmpty()

    /**
     * The lines for the files of [errors], per comment marker: an exemption comment for the rule of its first error
     * that is no [Scanner.ALLOW], and the form of an exemption comment when one of the errors is an `ALLOW` error.
     */
    fun lines(errors: List<ScanFinding>): List<String> =
        errors.groupBy { marker(it.path) }.flatMap { (marker, findings) ->
            val rule = findings.firstOrNull { it.rule != Scanner.ALLOW }?.rule
            listOfNotNull(
                rule?.let {
                    "Where a case is justified, write `$marker ${directive(it)}` on its line or on the line above."
                },
                (
                    "Correct each exemption comment of an ALLOW error to the form `$marker ${directive()}`, with the " +
                        "ID of a rule of the catalog in place of <ID> and a reason of at least two words, or delete " +
                        "it when it covers no finding."
                ).takeIf { findings.any { it.rule == Scanner.ALLOW } }
            )
        }

    /** The exemption comment for [rule] without the comment marker, such as `ADR-NNN code-slop: allow I5 <reason>`. */
    fun directive(rule: String = "<ID>"): String = "${prefix}code-slop: allow $rule <reason>"

    private fun marker(path: String): String =
        (Languages.of(path)?.syntax as? Syntax.CLike)?.lineComments?.firstOrNull() ?: "#"

    private fun example(pattern: String): String =
        pattern
            .replace(Regex("""\\d\{(\d+)}""")) { "N".repeat(it.groupValues[1].toInt()) }
            .replace("\\d+", "N")
            .replace("\\S+", "<link>")
            .replace("s?", "s")
            .replace("\\", "")
}

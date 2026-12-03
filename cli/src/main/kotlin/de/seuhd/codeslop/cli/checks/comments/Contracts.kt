package de.seuhd.codeslop.cli.checks.comments

import de.seuhd.codeslop.cli.lang.SourceFile

/**
 * The declarations without a doc comment that `contract-has-doc-comment` reports in a language whose comment profile
 * names `contract-lead`. A library is a file without a shebang outside the tests of its language, which runs only in a
 * script that sources it. Each match of the pattern outside the function bodies of a library is a contract.
 */
class Contracts(
    private val syntax: CommentSyntax
) {
    /** The line and the text of each contract of [file] without a doc comment of [groups] right above it. */
    fun undocumented(
        file: SourceFile,
        groups: List<CommentGroup>
    ): List<Pair<Int, String>> {
        val lead = syntax.contractLead?.takeIf { library(file) }
        val skipped by lazy {
            val bodies = syntax.functionLead?.let { FunctionBodies(it, syntax.typeBraces).lines(file) }.orEmpty()
            val documented = groups.filter { it.isDoc && it.text.joinToString("").isNotBlank() }.map { it.endLine + 1 }
            bodies.flatten().toSet() + documented
        }
        return lead
            ?.findAll(file.code)
            .orEmpty()
            .map { file.lineOf(it.range.last) to it.value.trim() }
            .filter { (line, _) -> line !in skipped }
            .toList()
    }

    private fun library(file: SourceFile): Boolean =
        !file.text.startsWith("#!") && file.language.testPatterns.none { it.containsMatchIn(file.path) }
}

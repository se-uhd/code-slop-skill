package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.check.row
import de.seuhd.codeslop.cli.lang.shell.ShellTree
import de.seuhd.codeslop.cli.lang.shell.Shfmt

/** The rows of the shell files without a syntax tree (ADR 029), from the tree of each file by its path. */
object UnreadShellFiles {
    /** A row of each file that shfmt cannot parse. */
    fun unparsed(trees: Map<String, ShellTree>): List<String> = rows(trees, Shfmt.Cause.UNPARSED)

    /** One row for all files, at the first of them, when shfmt is missing, and a row of each file whose run failed. */
    fun failed(trees: Map<String, ShellTree>): List<String> =
        rows(trees, Shfmt.Cause.MISSING).take(1).map { "$it. $EVERY_FILE" } + rows(trees, Shfmt.Cause.FAILED)

    private fun rows(
        trees: Map<String, ShellTree>,
        cause: Shfmt.Cause
    ): List<String> =
        trees.filterValues { it.cause == cause }.map { [path, tree] -> row(KIND, "$NO_TREE ${tree.failure}", path) }

    private const val KIND = "unread-shell-file"
    private const val EVERY_FILE = "The same holds for every other shell file that the scan reads."
    private const val NO_TREE =
        "has no syntax tree from shfmt, so the shell and Bats detectors read nothing in it " +
            "(docs/consumers/install.md, \"Pin shfmt\"):"
}

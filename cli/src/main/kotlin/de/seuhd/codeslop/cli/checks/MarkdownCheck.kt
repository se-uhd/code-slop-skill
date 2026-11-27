package de.seuhd.codeslop.cli.checks

import de.seuhd.codeslop.cli.check.Check
import de.seuhd.codeslop.cli.check.CheckRequest
import de.seuhd.codeslop.cli.check.CheckResult

/**
 * Checks the limits and the structure of each Markdown file. The branch `checkers` replaces this placeholder, which
 * reports nothing.
 */
class MarkdownCheck : Check {
    override val name = "check-markdown"

    override fun check(request: CheckRequest): CheckResult = CheckResult()
}

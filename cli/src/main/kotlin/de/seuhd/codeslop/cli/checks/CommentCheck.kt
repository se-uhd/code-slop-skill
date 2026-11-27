package de.seuhd.codeslop.cli.checks

import de.seuhd.codeslop.cli.check.Check
import de.seuhd.codeslop.cli.check.CheckRequest
import de.seuhd.codeslop.cli.check.CheckResult

/** Checks the comments of each code file. The branch `checkers` replaces this placeholder, which reports nothing. */
class CommentCheck : Check {
    override val name = "check-comments"

    override fun check(request: CheckRequest): CheckResult = CheckResult()
}

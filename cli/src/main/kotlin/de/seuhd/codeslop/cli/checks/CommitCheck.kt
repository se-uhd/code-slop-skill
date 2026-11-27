package de.seuhd.codeslop.cli.checks

import de.seuhd.codeslop.cli.check.Check
import de.seuhd.codeslop.cli.check.CheckRequest
import de.seuhd.codeslop.cli.check.CheckResult

/** Checks the message of each commit. The branch `checkers` replaces this placeholder, which reports nothing. */
class CommitCheck : Check {
    override val name = "check-commit"

    override fun check(request: CheckRequest): CheckResult = CheckResult()
}

package de.seuhd.codeslop.cli.support

import java.nio.file.Path

// External: https://git-scm.com/docs/git-commit Git takes the dates of a commit from GIT_AUTHOR_DATE and
// GIT_COMMITTER_DATE, which [date] sets where it is given
internal fun isolatedGit(
    root: Path,
    args: List<String>,
    date: String? = null
): ProcessBuilder =
    ProcessBuilder(listOf("git", "-C", root.toString()) + args).apply {
        date?.let { environment()["GIT_AUTHOR_DATE"] = it }
        date?.let { environment()["GIT_COMMITTER_DATE"] = it }
        environment()["GIT_CONFIG_GLOBAL"] = "/dev/null"
        environment()["GIT_CONFIG_NOSYSTEM"] = "1"
        environment()["GIT_CONFIG_COUNT"] = CONFIG.size.toString()
        CONFIG.forEachIndexed { index, (key, value) ->
            environment()["GIT_CONFIG_KEY_$index"] = key
            environment()["GIT_CONFIG_VALUE_$index"] = value
        }
    }

// External: https://git-scm.com/docs/git-maintenance a commit can start maintenance in the background, which then
// writes into .git after the test ends, so that the deletion of the temporary directory of the test fails
private val CONFIG =
    listOf(
        "user.useConfigOnly" to "true",
        "gc.auto" to "0",
        "gc.autoDetach" to "false",
        "maintenance.auto" to "false"
    )

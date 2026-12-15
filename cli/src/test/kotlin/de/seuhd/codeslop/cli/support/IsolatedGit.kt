package de.seuhd.codeslop.cli.support

import java.nio.file.Path

internal fun isolatedGit(
    root: Path,
    args: List<String>
): ProcessBuilder =
    ProcessBuilder(listOf("git", "-C", root.toString()) + args).apply {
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

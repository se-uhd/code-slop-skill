package de.seuhd.codeslop.cli.support

import java.nio.file.Path

internal fun isolatedGit(
    root: Path,
    args: List<String>
): ProcessBuilder =
    ProcessBuilder(listOf("git", "-C", root.toString()) + args).apply {
        environment()["GIT_CONFIG_GLOBAL"] = "/dev/null"
        environment()["GIT_CONFIG_NOSYSTEM"] = "1"
        environment()["GIT_CONFIG_COUNT"] = "1"
        environment()["GIT_CONFIG_KEY_0"] = "user.useConfigOnly"
        environment()["GIT_CONFIG_VALUE_0"] = "true"
    }

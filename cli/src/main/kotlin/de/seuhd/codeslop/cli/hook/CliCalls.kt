package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.vendored.Layout

// ADR-016 the one recognition of a call of the code-slop CLI, for GuardedPaths and ShellCommands. A call is a command
// named code-slop or as the runner, any java -jar, and mise with the word code-slop. The guard cannot tell the jar of
// the CLI from another jar. The CLI writes below the code-slop folder, as code-slop review-record does, and the shell
// sampler runs the value of --tests as a line
internal object CliCalls {
    /** The name of the CLI, under which the tables of ShellCommands list it. */
    const val NAME = "code-slop"

    private val NAMES = setOf(NAME, Layout.RUNNER_SCRIPT.substringAfterLast('/'))

    /** Whether the command [name] with its [words], which start with the name, runs the CLI. */
    fun runs(
        name: String,
        words: List<String>
    ): Boolean = name in NAMES || (name == "java" && "-jar" in words) || (name == "mise" && NAME in words)
}

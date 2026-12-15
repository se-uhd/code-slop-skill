package de.seuhd.codeslop.cli.vendor

import de.seuhd.codeslop.cli.lang.ShellCommands
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.shell.ShellLanguage
import de.seuhd.codeslop.cli.vendored.Layout

internal class HookCall(
    private val text: String
) {
    private val commands = ShellCommands(SourceFile(Layout.PRE_PUSH, ShellLanguage(), text)).logical

    /**
     * Whether the hook starts with a line of [SHEBANGS] and may run `set -e` or `set -eu`. It must then run the copy in
     * one of [FORMS], word by word without quotes, or alone after `set -e` or as its last command.
     */
    fun stopsPush(): Boolean {
        val errexit = SETS.any { runs(0, it) }
        val start = if (errexit) 1 else 0
        val alone = runs(start, ALONE) && (errexit || commands.lastIndex == 0)
        return text.lineSequence().first().trim() in SHEBANGS && (alone || FORMS.any { runs(start, it) })
    }

    /** Whether the script names the copy, so that `vendor` keeps a stub for each way in which it can run the copy. */
    fun namesCopy(): Boolean = Layout.CALLED_PRE_PUSH in text

    private fun runs(
        from: Int,
        form: List<Step>
    ): Boolean =
        form.withIndex().all { (offset, step) ->
            commands.getOrNull(from + offset)?.let(step::matches) == true
        }

    private class Step(
        private val words: List<String>,
        private val operators: Set<String?>
    ) {
        fun matches(command: ShellCommands.Command): Boolean {
            val actual = command.words.map(ShellCommands::unquoted)
            return command.operator in operators && actual.size == words.size &&
                actual.zip(words).all { (word, expected) -> word == expected || (expected == COPY && copy(word)) }
        }
    }

    private companion object {
        private const val COPY = "<copy>"
        private val END = setOf(null, ";")
        private val CALL = listOf(COPY, "$@")
        private val EXIT = Step(listOf("exit", "1"), END)
        private val SHEBANGS = setOf("#!/bin/sh", "#!/bin/bash", "#!/usr/bin/env sh", "#!/usr/bin/env bash")
        private val SETS = listOf("-e", "-eu").map { listOf(Step(listOf("set", it), END)) }
        private val ALONE = listOf(Step(CALL, END))
        private val FORMS =
            listOf(
                listOf(Step(listOf("exec") + CALL, END)),
                listOf(Step(CALL, setOf("||")), EXIT),
                listOf(
                    Step(listOf("refs=$(cat)"), END),
                    Step(listOf("printf", "%s\\n", $$"$refs"), setOf("|")),
                    Step(CALL, setOf("||")),
                    EXIT
                )
            )

        fun copy(word: String): Boolean = word == Layout.CALLED_PRE_PUSH || word.endsWith("/${Layout.CALLED_PRE_PUSH}")
    }
}

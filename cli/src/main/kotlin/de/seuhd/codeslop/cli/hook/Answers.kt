package de.seuhd.codeslop.cli.hook

// ADR-016 the refusals and questions that ShellGuard collects for one line, and their texts. Claude Code and pi with a
// UI ask the user. Codex and pi without a UI cannot ask, so the guard turns a question into a refusal that names the
// terminal
internal class Answers {
    private val refusals = linkedSetOf<String>()
    private val questions = linkedSetOf<String>()

    /** Refuses the line with [reason], one of the texts in the companion object. */
    fun refuse(reason: String) {
        refusals += reason
    }

    /** Asks the user about the line because of [reason], a clause such as "git runs another command". */
    fun ask(reason: String) {
        questions += reason
    }

    /**
     * Combines the refusals and questions with [push], the decision of [PushGuard], into one for [client], which can
     * put a question to the user where [canAsk] holds ([HookEvent.canAsk]).
     */
    fun decision(
        client: String,
        push: TextGuard.Decision?,
        canAsk: Boolean
    ): TextGuard.Decision? {
        val asked = (push as? TextGuard.Decision.Ask)?.reason
        return when {
            refusals.isNotEmpty() -> {
                val pushed = (push as? TextGuard.Decision.Deny)?.reason
                TextGuard.Decision.Deny((refusals + listOfNotNull(pushed)).joinToString(" "))
            }

            push is TextGuard.Decision.Deny || (questions.isEmpty() && asked == null) -> {
                push
            }

            else -> {
                ask(client, questions.toList(), canAsk, asked)
            }
        }
    }

    companion object {
        /**
         * Returns the question for [client] with [reasons], followed by [also], the question of [PushGuard]. Where the
         * client cannot put a question to the user, [canAsk] is false, and the answer is a refusal that names a
         * terminal.
         */
        fun ask(
            client: String,
            reasons: List<String>,
            canAsk: Boolean,
            also: String? = null
        ): TextGuard.Decision {
            val joined = reasons.takeIf { it.isNotEmpty() }?.joinToString("; ")
            val text = listOfNotNull(joined?.let { "code-slop asks before this command, because $it." }, also)
            return when {
                !canAsk && client == PI -> TextGuard.Decision.Deny((text + PI_TERMINAL).joinToString(" "))
                !canAsk -> TextGuard.Decision.Deny((text + CODEX_TERMINAL).joinToString(" "))
                client == PI -> TextGuard.Decision.Ask((text + PI_ASKS).joinToString(" "))
                else -> TextGuard.Decision.Ask((text + CLAUDE_ASKS).joinToString(" "))
            }
        }

        const val CODEX = "codex"
        const val PI = "pi"
        private const val CODEX_TERMINAL =
            "Codex cannot ask the user, so code-slop refused the command. Ask the user to run it in a terminal."
        private const val PI_TERMINAL =
            "pi runs without a UI, so no one could be asked, and code-slop refused the command. Ask the user to run " +
                "it in a terminal."
        private const val PI_ASKS = "pi asks the user whether the command may run."
        private const val CLAUDE_ASKS =
            "Claude Code asks the user whether the command may run. When nobody can answer, as with claude -p, it " +
                "refuses the command."
        const val MAINTAINER =
            "code-slop refused the command: only the maintainer accepts a finding with review-record --maintainer, " +
                "in a terminal outside the agent session. Ask the maintainer to run it there, or fix the finding."

        const val CONFIG =
            "code-slop refused the command: it writes an alias, core.hooksPath, or an include into the Git " +
                "configuration, which lets git push without the pre-push hook. Ask the user to change the " +
                "configuration in a terminal."
        const val FOLDER =
            "code-slop refused the command: it writes to the code-slop folder in the Git directory, or it names a " +
                "path there and is not a reader such as cat or ls. The folder holds the review records and session " +
                "records. Only the code-slop CLI, such as code-slop review-record, writes there."
        const val CONFIG_FILE =
            "code-slop refused the command: it writes, replaces, or removes a Git configuration file, which can " +
                "hold an alias, core.hooksPath, or core.fsmonitor that lets git push without the pre-push hook. " +
                "A reader such as cat may read the file. Ask the user to change the configuration in a terminal."

        const val POWERSHELL =
            "the line is PowerShell that the guard cannot read as bash, and it contains a git push, the Git " +
                "directory, code-slop, hooksPath, review-record, or a session variable, or it writes or removes a " +
                "path that a pattern or a variable gives"

        const val REACHES_FOLDER =
            "the command writes to a pattern, an expansion, or a folder above the code-slop folder in the Git " +
                "directory, so it can change that folder, which holds the review records"
        const val LOST =
            "the line runs a command in a directory that the guard cannot resolve, and a word of the line contains " +
                "code-slop"
        const val LOST_PATTERN =
            "the line runs a command in a directory that the guard cannot resolve, after a cd to a path, a pattern, " +
                "or an expansion that can be the code-slop folder"
    }
}

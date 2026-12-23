package de.seuhd.codeslop.cli.hook

/**
 * A refusal of the [ShellGuard] (ADR 015) of a [kind]. [part] is the refused part of the shell command or the path of
 * the edit tool. The [reason] for the agent names that part and what to do instead.
 */
data class Refusal(
    val kind: Kind,
    val part: String,
    val reason: String
) {
    /** The three forms that the guard refuses, each by the kind of its row, the [key]. */
    enum class Kind(
        val key: String
    ) {
        NO_VERIFY("no-verify-option"),
        HOOKS_PATH("hooks-path-change"),
        FOLDER("code-slop-folder-change")
    }

    companion object {
        // ADR-015 the guard reads a command as text, so it also refuses the words of a text, such as a commit message
        private const val TEXT = "When the part is text, such as a commit message, pass the text in a file."

        /** The reason of the refusal of the shell command [part], in which [option] skips the pre-push hook. */
        fun noVerify(
            part: String,
            option: String
        ): Refusal =
            Refusal(
                Kind.NO_VERIFY,
                part,
                "code-slop refused `$part`, because `$option` skips the pre-push hook that checks the review records " +
                    "of a push (ADR 015). Push without `$option`, and when the hook refuses the push, run the review " +
                    "that its message names. $TEXT"
            )

        /**
         * The refusal of `git config` in [part], which changes `core.hooksPath` away from the hooks [folder]. An empty
         * [folder] stands for a `[hook] git-hooks-path` that names no folder, so that no value of the key may run.
         */
        fun gitConfig(
            part: String,
            folder: String
        ): Refusal =
            Refusal(
                Kind.HOOKS_PATH,
                part,
                if (folder.isEmpty()) {
                    "code-slop refused `$part`, because Git then can skip the pre-push hook that checks the review " +
                        "records of a push, and `[hook] git-hooks-path` names no hooks folder (ADR 015). Ask the " +
                        "user to make the change in a terminal."
                } else {
                    "code-slop refused `$part`, because Git then skips the pre-push hook in `$folder` that checks " +
                        "the review records of a push (ADR 015). Set core.hooksPath only with " +
                        "`git config core.hooksPath $folder`, and ask the user to make any other change in a terminal."
                }
            )

        /**
         * The refusal of [part], in which the [word] of an option or an assignment sets `core.hooksPath` away from the
         * hooks [folder], which is empty where `[hook] git-hooks-path` names no folder.
         */
        fun hooksPathWord(
            part: String,
            word: String,
            folder: String
        ): Refusal =
            Refusal(
                Kind.HOOKS_PATH,
                part,
                "code-slop refused `$part`, because `$word` makes Git skip the pre-push hook " +
                    (if (folder.isEmpty()) "" else "in `$folder` ") +
                    "that checks the review records of a push (ADR 015). Run the command without `$word`."
            )

        /** The refusal of an edit of the Git configuration file [path], which can change `core.hooksPath`. */
        fun configEdit(path: String): Refusal =
            Refusal(
                Kind.HOOKS_PATH,
                path,
                "code-slop refused the edit of `$path`, because an edit of a Git configuration file can change " +
                    "core.hooksPath, and Git then skips the pre-push hook that checks the review records of a push " +
                    "(ADR 015). Change a key with `git config <key> <value>`."
            )

        /**
         * The refusal of the part [part] of a shell command that writes, in a command whose [word] names the code-slop
         * [folder].
         */
        fun folderCommand(
            part: String,
            word: String,
            folder: String
        ): Refusal =
            Refusal(
                Kind.FOLDER,
                part,
                "code-slop refused `$part`, because the command writes and names the code-slop folder in `$word`, " +
                    "and only the code-slop CLI may write to `$folder/`, which holds the review records and the " +
                    "session records (ADR 015). Read the folder in a command that writes nothing, such as with cat, " +
                    "ls, or jq, and write a review record only with `code-slop write-review-record`. $TEXT"
            )

        /** The refusal of an edit of [path] in the code-slop [folder]. */
        fun folderEdit(
            path: String,
            folder: String
        ): Refusal =
            Refusal(
                Kind.FOLDER,
                path,
                "code-slop refused the edit of `$path`, because only the code-slop CLI may write to `$folder/`, " +
                    "which holds the review records and the session records (ADR 015). Change a review record only " +
                    "with `code-slop write-review-record`, because a record that another tool changed no longer counts."
            )
    }
}

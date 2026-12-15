package de.seuhd.codeslop.cli.vendor

import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.config.Toml
import de.seuhd.codeslop.cli.vendored.Copies
import de.seuhd.codeslop.cli.vendored.Layout

// ADR-016 the pre-push hook that runs check-review, which mise install turns on through core.hooksPath
internal class PushHook(
    private val copies: Copies,
    private val layout: Layout
) {
    /** The violations in the hooks, where [expected] holds the files that `vendor` writes ([Vendor.files]). */
    fun violations(expected: Map<String, String>): List<Violation> = listOfNotNull(ownHook(expected)) + postinstall()

    private fun ownHook(expected: Map<String, String>): Violation? {
        val hook = layout.prePush?.takeIf { it !in expected && copies.isFile(it) } ?: return null
        val name = Layout.CALLED_PRE_PUSH
        val call = "\"$(dirname \"$0\")/$name\" \"$@\""
        val message =
            "does not run $name, the code-slop vendor hook next to it, in a form that the check can confirm " +
                "stops the push when $name fails, as [review] required = true needs. The hook must start with " +
                "#!/bin/sh, #!/bin/bash, #!/usr/bin/env sh, or #!/usr/bin/env bash, may then run set -e or set -eu, " +
                "and must then go on with one of these forms: exec $call, " +
                "$call || exit 1, or $call alone after set -e or as the last command. Since $name reads the refs " +
                "from standard input, a hook with another command that reads them, such as git lfs pre-push, " +
                $$"first saves them with refs=$(cat) and then runs printf '%s\\n' \"$refs\" | $$call || exit 1. " +
                "The section \"Hooks\" of docs/review-before-a-push.md in code-slop lists the rules. Without " +
                "[review] required = true, code-slop vendor keeps $name as a hook that exits 0 while this hook " +
                "names it."
        return Violation(hook, null, message).takeUnless { stopsPush(copies.text(hook)) }
    }

    private fun postinstall(): List<Violation> =
        layout.hooks
            ?.trimEnd('/')
            ?.takeIf { it.isNotEmpty() }
            ?.let { dir ->
                val commands = MISE_CONFIGS.filter(copies::isFile).flatMap(::commands)
                val message =
                    "has no [hooks] postinstall that sets core.hooksPath to $dir, so mise install does not turn on " +
                        "the pre-push hook. Add: postinstall = \"git config core.hooksPath $dir\""
                val found = commands.firstOrNull { "core.hooksPath" in it && dir in it } != null
                listOfNotNull(Violation("mise.toml", null, message).takeIf { !found })
            }.orEmpty()

    private fun commands(file: String): List<String> {
        val table = runCatching { Toml.parse(copies.text(file))["hooks"] as? Map<*, *> }.getOrNull()
        val value = table?.get("postinstall")
        return (value as? List<*>)?.filterIsInstance<String>() ?: listOfNotNull(value as? String)
    }

    companion object {
        /** Whether the shell script [text] runs [Layout.CALLED_PRE_PUSH] in a form that stops the push ([HookCall]). */
        fun stopsPush(text: String): Boolean = HookCall(text).stopsPush()

        /** Whether the shell script [text] names [Layout.CALLED_PRE_PUSH], also in a comment ([HookCall]). */
        fun namesCopy(text: String): Boolean = HookCall(text).namesCopy()

        private val MISE_CONFIGS =
            listOf(
                "mise.toml",
                ".mise.toml",
                "mise/config.toml",
                ".mise/config.toml",
                ".config/mise.toml",
                ".config/mise/config.toml"
            )
    }
}

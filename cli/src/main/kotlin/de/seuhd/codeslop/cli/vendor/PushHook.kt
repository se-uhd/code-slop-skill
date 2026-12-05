package de.seuhd.codeslop.cli.vendor

import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.config.Toml
import de.seuhd.codeslop.cli.hook.ShellCommands

// ADR-016 the hook pre-push of check-review, which mise install turns on through core.hooksPath
internal class PushHook(
    private val copies: Copies,
    private val layout: Layout,
    private val hooks: String?
) {
    /** The violations of the hooks, where [expected] holds the files of `vendor` ([Vendor.files]). */
    fun violations(expected: Map<String, String>): List<Violation> = listOfNotNull(ownHook(expected)) + postinstall()

    private fun ownHook(expected: Map<String, String>): Violation? {
        val hook = layout.prePush?.takeIf { it !in expected && copies.isFile(it) } ?: return null
        val name = Layout.CALLED_PRE_PUSH
        val message =
            "does not run $name, the hook of code-slop vendor next to it, as a command, so check-review checks no " +
                "push, which [review] required = true needs. Run it with the arguments and the standard input of " +
                "the hook: \"$(dirname \"$0\")/$name\" \"$@\" || exit 1. Without [review] " +
                "required = true, code-slop vendor keeps $name as a hook that exits 0 while this hook calls it."
        return Violation(hook, null, message).takeUnless { calls(copies.text(hook)) }
    }

    private fun postinstall(): List<Violation> {
        val dir = hooks?.trimEnd('/')?.takeIf { it.isNotEmpty() } ?: return emptyList()
        val found =
            MISE_CONFIGS.filter(copies::isFile).any { file ->
                val value =
                    runCatching {
                        (
                            Toml.parse(
                                copies.text(file)
                            )["hooks"] as? Map<*, *>
                        )?.get("postinstall")
                    }.getOrNull()
                val commands = (value as? List<*>)?.filterIsInstance<String>() ?: listOfNotNull(value as? String)
                commands.any { "core.hooksPath" in it && dir in it }
            }
        val message =
            "has no [hooks] postinstall that sets core.hooksPath to $dir, so mise install does not turn on the hook " +
                "pre-push. Add: postinstall = \"git config core.hooksPath $dir\""
        return listOfNotNull(Violation("mise.toml", null, message).takeIf { !found })
    }

    companion object {
        /**
         * Whether the shell script [text] runs [Layout.CALLED_PRE_PUSH] as a command, by its path or through `exec`,
         * and does not only name it, such as in a comment or in the argument of `echo`.
         */
        fun calls(text: String): Boolean =
            ShellCommands.of(text) { null }.commands.any { it.name == Layout.CALLED_PRE_PUSH }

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

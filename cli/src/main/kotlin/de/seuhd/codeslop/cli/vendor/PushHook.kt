package de.seuhd.codeslop.cli.vendor

import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.config.Toml

// ADR-016 the hook pre-push of check-review, which mise install turns on through core.hooksPath
internal class PushHook(
    private val copies: Copies,
    private val layout: Layout,
    private val hooks: String?
) {
    fun violations(expected: Map<String, String>): List<Violation> {
        val hook = layout.prePush
        val own = hook != null && hook !in expected && copies.isFile(hook) && CHECK_REVIEW !in copies.text(hook)
        val message = "does not run code-slop $CHECK_REVIEW, which [review] required = true needs."
        return listOfNotNull(Violation(hook.orEmpty(), null, message).takeIf { own }) + postinstall()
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

    private companion object {
        const val CHECK_REVIEW = "check-review"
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

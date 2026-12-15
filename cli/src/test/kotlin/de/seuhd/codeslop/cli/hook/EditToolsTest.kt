package de.seuhd.codeslop.cli.hook

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/**
 * The edit tools of [ShellGuard.EDITS], which the launcher must name in the case in which Claude Code, Codex, and pi
 * send them. The launcher lets an edit tool that it does not name run without the guard.
 */
class EditToolsTest {
    @Test
    fun `names in the edit pattern of the launcher each edit tool of the guard in the case of each client`() {
        val launcher = checkNotNull(EDITS.find(PluginHooks.launcher())).groupValues[1].split('|')
        val template =
            PluginHooks
                .matchers()
                .getValue("PreToolUse")
                .flatten()
                .filter { it.lowercase() in ShellGuard.EDITS }

        assertThat(launcher.map { it.lowercase() }.toSet()).isEqualTo(ShellGuard.EDITS)
        assertThat(template).isNotEmpty()
        assertThat(launcher).containsAll(template).contains("edit", "write", "apply_patch")
    }

    private companion object {
        val EDITS = Regex("""(?m)^edits='([^']*)'$""")
    }
}

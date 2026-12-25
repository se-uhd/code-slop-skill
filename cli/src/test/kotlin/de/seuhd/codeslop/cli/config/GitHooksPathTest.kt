package de.seuhd.codeslop.cli.config

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/**
 * The single reader of the Git hooks directory, which `install-vendored-copy`, the check for exempt changes, and the
 * push guard share.
 */
class GitHooksPathTest {
    @Test
    fun `reads the directory of hook git-hooks-path, and the default without the key`() {
        val named = Config(mapOf("hook" to mapOf("git-hooks-path" to "tools/hooks")))

        assertThat(GitHooksPath.of(named)).isEqualTo("tools/hooks")
        assertThat(GitHooksPath.of(Config.EMPTY)).isEqualTo(".githooks")
    }
}

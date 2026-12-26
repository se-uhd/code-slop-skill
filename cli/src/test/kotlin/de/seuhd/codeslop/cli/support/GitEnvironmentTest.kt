package de.seuhd.codeslop.cli.support

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path

class GitEnvironmentTest {
    @Test
    fun `the tests run without a Git configuration or an ignore file of the machine or of the user`() {
        val environment = System.getenv()

        assertThat(environment)
            .containsEntry("GIT_CONFIG_GLOBAL", "/dev/null")
            .containsEntry("GIT_CONFIG_NOSYSTEM", "1")
            .containsEntry("GIT_CONFIG_COUNT", "0")
            .doesNotContainKey("GIT_CONFIG_PARAMETERS")
            .containsKey("XDG_CONFIG_HOME")
        assertThat(Files.exists(Path.of(environment.getValue("XDG_CONFIG_HOME"), "git", "ignore"))).isFalse()
    }
}

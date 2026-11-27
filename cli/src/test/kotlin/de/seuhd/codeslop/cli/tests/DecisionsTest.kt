package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.config.Config
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class DecisionsTest {
    @TempDir
    lateinit var work: Path

    @Test
    fun `accepts a reason of two words and names the configuration file of each decision`() {
        val root = work.toRealPath()
        Files.createDirectories(root.resolve("config"))
        Files.writeString(
            root.resolve("config/code-slop.toml"),
            "[tests.rules.I5]\nenabled = false\nreason = \"real timers\"\n\n[tests.rules.N5]\nenabled = false\n"
        )

        val decisions = Decisions(root, Config.load(root))

        assertThat(decisions.notes)
            .singleElement()
            .asString()
            .startsWith("config/code-slop.toml")
            .contains("I5")
        assertThat(decisions.violations)
            .singleElement()
            .asString()
            .startsWith("config/code-slop.toml")
            .contains("N5")
    }
}

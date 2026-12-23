package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.config.Config
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/** `scan-tests` reads only the files of a language with test patterns, also among the files that `include` names. */
class UnscannedLanguagesTest {
    @TempDir
    lateinit var root: Path

    @Test
    fun `leaves out the files of Lua and TOML, also those that include names, and reads those of Python`() {
        val include = listOf("checks/*.lua", "checks/*.toml", "checks/*.py")
        val files = TestFiles(root, Config(mapOf("tests" to mapOf("include" to include))))

        val paths = listOf("spec/cart_spec.lua", "checks/a.lua", "checks/a.toml", "tests/test_cart.py", "checks/a.py")

        assertThat(paths.map(files::isTest)).containsExactly(false, false, false, true, true)
        assertThat(listOf("src/cart.lua", "lua/cart_spec.lua").map(files::isProduction)).containsExactly(true, true)
    }
}

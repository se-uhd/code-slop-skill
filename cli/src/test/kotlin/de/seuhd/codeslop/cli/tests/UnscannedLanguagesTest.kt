package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.config.Config
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/** The scanner leaves out the test files of a language that it does not read, also those that `include` names. */
class UnscannedLanguagesTest {
    @Test
    fun `leaves out the tests of Lua and reads those of Python`() {
        val config = Config(mapOf("tests" to mapOf("include" to listOf("checks/*.lua", "checks/*.py"))))
        val files = TestFiles(config)

        val paths = listOf("spec/cart_spec.lua", "checks/cart.lua", "tests/test_cart.py", "checks/cart.py")

        assertThat(paths.map(files::isTest)).containsExactly(false, false, true, true)
        assertThat(files.isProduction("src/cart.lua")).isTrue()
    }
}

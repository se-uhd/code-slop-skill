package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.config.Config
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class TestFilesTest {
    private val files = TestFiles(Config.EMPTY)

    @Test
    fun `tells tests from production files by the patterns of the languages`() {
        assertThat(files.languageOf("src/test/kotlin/ATest.kt")?.id).isEqualTo("kotlin")
        assertThat(files.languageOf("cart_test.go")?.id).isEqualTo("go")
        assertThat(files.isTest("src/main/kotlin/A.kt")).isFalse()
        assertThat(files.isTest("README.md")).isFalse()
        assertThat(files.isProduction("src/main/kotlin/A.kt")).isTrue()
        assertThat(files.isProduction("src/test/kotlin/ATest.kt")).isFalse()
        assertThat(files.isProduction("README.md")).isFalse()
    }

    @Test
    fun `skips generated files`() {
        assertThat(files.isTest("build/src/test/kotlin/ATest.kt")).isFalse()
        assertThat(files.isTest("web/node_modules/lib/a.test.ts")).isFalse()
        assertThat(files.isProduction("dist/cart.js")).isFalse()
        assertThat(files.isProduction("web/dist/cart.js")).isTrue()
        assertThat(files.isProduction("types/cart.d.ts")).isFalse()
        assertThat(files.isProduction("cart.min.js")).isFalse()
        assertThat(files.isProduction("web/cart.ts")).isTrue()
    }

    @Test
    fun `adds tests with include and removes them with exclude`() {
        val config =
            Config(
                mapOf(
                    "tests" to
                        mapOf("include" to listOf("checks/*.kt"), "exclude" to listOf("src/test/kotlin/fixtures/**"))
                )
            )
        val configured = TestFiles(config)

        assertThat(configured.languageOf("checks/Rules.kt")?.id).isEqualTo("kotlin")
        assertThat(configured.isProduction("checks/Rules.kt")).isFalse()
        assertThat(configured.isTest("src/test/kotlin/fixtures/ATest.kt")).isFalse()
        assertThat(configured.isTest("src/test/kotlin/ATest.kt")).isTrue()
    }
}

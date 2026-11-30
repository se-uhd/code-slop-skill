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
    fun `adds tests with include and removes them with an entry of exclude that names a reason`() {
        val exclude = listOf(mapOf("path" to "src/test/kotlin/fixtures/**", "reason" to "copies of other tests"))
        val config = Config(mapOf("tests" to mapOf("include" to listOf("checks/*.kt"), "exclude" to exclude)))
        val configured = TestFiles(config)

        assertThat(configured.languageOf("checks/Rules.kt")?.id).isEqualTo("kotlin")
        assertThat(configured.isProduction("checks/Rules.kt")).isFalse()
        assertThat(configured.isTest("src/test/kotlin/fixtures/ATest.kt")).isFalse()
        assertThat(configured.isTest("src/test/kotlin/ATest.kt")).isTrue()
    }

    @Test
    fun `excludes nothing with a plain glob or an entry without a path or a reason of two words`() {
        val exclude =
            listOf(
                "a/**",
                mapOf("path" to "b/**", "reason" to "copies"),
                mapOf("path" to " ", "reason" to "copies of tests"),
                mapOf("reason" to "copies of tests"),
                mapOf("path" to "e/**", "reason" to "copies of tests")
            )
        val config = Config(mapOf("tests" to mapOf("exclude" to exclude)))

        val exclusions = TestFiles.exclusions(config)

        assertThat(exclusions.map { it.reason }).containsExactly(null, null, null, null, "copies of tests")
        assertThat(exclusions.map { it.path }).containsExactly("a/**", "b/**", "", "", "e/**")
        assertThat(listOf("a", "b", "e").map { TestFiles(config).isTest("$it/ATest.kt") })
            .containsExactly(true, true, false)
    }
}

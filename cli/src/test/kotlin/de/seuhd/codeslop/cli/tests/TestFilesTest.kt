package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.ConfigException
import de.seuhd.codeslop.cli.config.Toml
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.nio.file.Files
import java.nio.file.Path

class TestFilesTest {
    @TempDir
    lateinit var root: Path

    private val files by lazy { TestFiles(root, Config.EMPTY) }

    @ParameterizedTest(name = "{0} with {1}")
    @CsvSource(
        delimiter = '|',
        value = [
            "tests/nas-acme/iptables | #!/usr/bin/env bash | shell",
            "test/stub | #!/bin/sh | shell",
            "spec/nas-acme/iptables | #!/usr/bin/env bash | shell",
            "specs/stub | #!/bin/sh | shell",
            "tests/nas-acme/helper.sh | #!/usr/bin/env bash | ''",
            "bin/iptables | #!/usr/bin/env bash | ''",
            "testsuite/iptables | #!/usr/bin/env bash | ''",
            "tests/notes | plain text | ''",
            "tests/fake | #!/usr/bin/env lua | ''",
            "tests/excluded/stub | #!/usr/bin/env bash | ''",
            "src/test/resources/fixtures/stub | #!/bin/sh | shell",
            "cli/src/main/resources/tests/stub | #!/bin/sh | ''"
        ]
    )
    fun `takes a script without an extension in a directory of the tests by its shebang as a support file`(
        path: String,
        shebang: String,
        language: String
    ) {
        val excluded = "[tests]\nexclude = [{ path = \"tests/excluded/**\", reason = \"the stubs of a test\" }]\n"

        assertThat(
            TestFiles(root, Config(Toml.parse(excluded))).supportOf(path, shebang)?.id.orEmpty()
        ).isEqualTo(language)
    }

    @Test
    fun `distinguishes tests from production files by the patterns of the languages`() {
        assertThat(files.languageOf("src/test/kotlin/ATest.kt")?.id).isEqualTo("kotlin")
        assertThat(files.languageOf("cart_test.go")?.id).isEqualTo("go")
        assertThat(files.isTest("src/main/kotlin/A.kt")).isFalse()
        assertThat(files.isTest("README.md")).isFalse()
        assertThat(files.isProduction("src/main/kotlin/A.kt")).isTrue()
        assertThat(files.isProduction("src/test/kotlin/ATest.kt")).isFalse()
        assertThat(files.isProduction("README.md")).isFalse()
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(
        delimiter = '|',
        value = [
            "cli/src/main/kotlin/app/tests/Scanner.kt | true",
            "src/commonMain/kotlin/fixtures/Orders.kt | true",
            "src/main/kotlin/mocks/Server.kt | true",
            "tests/Scanner.kt | false",
            "src/fixtures/Orders.kt | false",
            "spec/support/helper.ts | false",
            "specs/helpers/server.ts | false",
            ".github/scripts/Release.kt | false"
        ]
    )
    fun `counts a test directory below a production source set as production code`(
        path: String,
        production: Boolean
    ) {
        assertThat(files.isProduction(path)).isEqualTo(production)
        assertThat(TestFiles.inSupportDirectory(path)).isEqualTo(!production)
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
        val configured = TestFiles(root, config)

        assertThat(configured.languageOf("checks/Rules.kt")?.id).isEqualTo("kotlin")
        assertThat(configured.isProduction("checks/Rules.kt")).isFalse()
        assertThat(configured.isTest("src/test/kotlin/fixtures/ATest.kt")).isFalse()
        assertThat(configured.isTest("src/test/kotlin/ATest.kt")).isTrue()
    }

    @Test
    fun `excludes nothing with a plain glob or an entry without a path or a reason`() {
        val exclude =
            listOf(
                "a/**",
                mapOf("path" to "b/**", "reason" to " "),
                mapOf("path" to " ", "reason" to "copies of tests"),
                mapOf("reason" to "copies of tests"),
                mapOf("path" to "e/**", "reason" to "copies of tests")
            )
        val config = Config(mapOf("tests" to mapOf("exclude" to exclude)))

        val exclusions = TestFiles.exclusions(config)

        assertThat(exclusions.map { it.reason }).containsExactly(null, null, null, null, "copies of tests")
        assertThat(exclusions.map { it.path }).containsExactly("a/**", "b/**", "", "", "e/**")
        assertThat(listOf("a", "b", "e").map { TestFiles(root, config).isTest("$it/ATest.kt") })
            .containsExactly(true, true, false)
    }

    @Test
    fun `refuses an exclude that is no array of globs and tables, and a path or a reason that is no string`() {
        val values =
            listOf(
                "gen/**" to "[tests] exclude",
                listOf(3) to "[tests] exclude",
                listOf(mapOf("path" to 3)) to "[tests.exclude] path",
                listOf(mapOf("path" to "a/**", "reason" to 1)) to "[tests.exclude] reason"
            )

        assertThat(values).allSatisfy { [value, key] ->
            assertThatThrownBy { TestFiles.exclusions(Config(mapOf("tests" to mapOf("exclude" to value)))) }
                .isInstanceOf(ConfigException::class.java)
                .hasMessageStartingWith("$key ")
        }
    }

    @Test
    fun `finds the language of a script without an extension by its shebang`() {
        Files.createDirectories(root.resolve("bin"))
        Files.createDirectories(root.resolve("tests"))
        Files.writeString(root.resolve("bin/notify"), "#!/usr/bin/env bash\necho sent\n")
        Files.writeString(root.resolve("bin/README"), "The scripts of the server.\n")
        Files.writeString(root.resolve("tests/fake-curl"), "#!/bin/sh\necho ok\n")
        val config = Config(mapOf("tests" to mapOf("include" to listOf("tests/*"))))

        assertThat(files.production("bin/notify")?.id).isEqualTo("shell")
        assertThat(files.isProduction("bin/README")).isFalse()
        assertThat(files.isProduction("tests/fake-curl")).isFalse()
        assertThat(TestFiles(root, config).languageOf("tests/fake-curl")?.id).isEqualTo("shell")
    }
}

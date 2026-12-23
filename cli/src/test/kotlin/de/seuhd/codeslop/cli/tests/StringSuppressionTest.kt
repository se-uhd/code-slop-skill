package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.config.Config
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource
import java.nio.file.Files
import java.nio.file.Path

/**
 * A suppression comment counts only in a comment, and the same text in a string literal suppresses nothing. This also
 * holds after a Kotlin or Swift raw string with content that ends in a quote, and after the text of a JSX element.
 */
class StringSuppressionTest {
    @TempDir
    lateinit var root: Path

    @ParameterizedTest(name = "{0}")
    @MethodSource("files")
    fun `a string literal that holds a suppression comment exempts nothing`(
        path: String,
        text: String,
        error: String
    ) {
        val file = root.resolve(path)
        Files.createDirectories(file.parent)
        Files.writeString(file, text)

        val result = Scanner(root, Config.EMPTY, files = listOf(path)).scan(listOf(path))

        assertThat(result.errors.map { "${it.rule}:${it.line}" }).containsExactly(error)
    }

    companion object {
        private const val SUPPRESSION = "// code-slop: allow-file fixed-wait,neverfail-test the text of a string"

        @JvmStatic
        fun files(): List<Arguments> =
            listOf(
                Arguments.of(
                    "src/test/kotlin/ATest.kt",
                    "import org.junit.jupiter.api.Test\n\nclass ATest {\n" +
                        "    val s = \"\"\"a \"\"\"\" + \" $SUPPRESSION\"\n" +
                        "\n    @Test\n    fun a() {\n        Thread.sleep(1)\n    }\n}\n",
                    "fixed-wait:8"
                ),
                Arguments.of(
                    "Tests/ATests.swift",
                    "import XCTest\n\nfinal class ATests: XCTestCase {\n    let s = ##\"a \"# $SUPPRESSION\"##\n\n" +
                        "    func testA() {\n        sleep(1)\n    }\n}\n",
                    "fixed-wait:7"
                ),
                Arguments.of(
                    "src/view.test.tsx",
                    "import { test } from \"vitest\";\n\nrender(<p>it's</p>); const s = \"x' $SUPPRESSION\";\n" +
                        "test.skip(\"a\", () => {});\n",
                    "neverfail-test:4"
                )
            )
    }
}

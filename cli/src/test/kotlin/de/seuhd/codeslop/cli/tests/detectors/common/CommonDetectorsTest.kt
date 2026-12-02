package de.seuhd.codeslop.cli.tests.detectors.common

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.ScanContext
import de.seuhd.codeslop.cli.tests.TestFiles
import de.seuhd.codeslop.cli.tests.detectors.Detection
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class CommonDetectorsTest {
    @TempDir
    lateinit var root: Path

    private val path = "src/test/kotlin/CartTest.kt"
    private val cart = "src/main/kotlin/Cart.kt"
    private val production =
        mapOf(cart to $$"fun message(n: Int) = \"The cart holds $n items and no more.\"\nval short = \"two words\"\n")

    private fun lines(
        detector: Detector,
        text: String,
        files: Map<String, String> = production,
        config: Config = Config.EMPTY
    ) = Detection(root, config).lines(detector, path, text, files)

    private fun minWords(
        rule: String,
        words: Long
    ) = Config(mapOf("tests" to mapOf("rules" to mapOf(rule to mapOf("min-words" to words)))))

    private fun hash(
        file: String,
        text: String,
        symbol: String
    ): String? {
        Files.createDirectories(root.resolve(file).parent)
        Files.writeString(root.resolve(file), text)
        return Follows.hash(context(listOf(file)), file, symbol)
    }

    private fun source(path: String) = mapOf(path to "let empty = \"the cart is empty and closed\"\n")

    private fun context(files: List<String>) =
        ScanContext(root, Config.EMPTY, TestFiles(root, Config.EMPTY), emptyList(), files)

    private val asserted =
        """
        assertThat(message(3)).isEqualTo("The cart holds 3 items and no more.")
        assertThat(message(3)).doesNotContain("The cart holds")
        val text = "The cart holds 3 items"
        assertThat(label).isEqualTo("two words")
        assertThat(other).isEqualTo("something else entirely here")
        assertThat(message(3)).contains("items and no")
        """.trimIndent()

    @Test
    fun `finds an asserted text that the production code spells out as well`() {
        assertThat(lines(TextSpelledTwice(), asserted)).containsExactly(1, 6)
        assertThat(
            lines(TextSpelledTwice(), asserted, config = minWords("repeats-production-text", 2))
        ).containsExactly(1, 4, 6)
        assertThat(lines(TextSpelledTwice(), asserted, files = emptyMap())).isEmpty()
    }

    @Test
    fun `counts a template once, by the first literal part that the production code spells out`() {
        val text =
            $$"assertThat(message(n)).isEqualTo(\"The cart holds ${n} items and no more.\")\n" +
                $$"assertThat(message(n)).isEqualTo(\"${n} items and no more. The rest is prose of this test\")\n" +
                $$"assertThat(message(n)).isEqualTo(\"${n} words of prose that no production string has\")\n" +
                $$"assertThat(message(n)).isEqualTo(\"The cart holds ${\"${n} items and no more.\"}\")\n"

        assertThat(lines(TextSpelledTwice(), text)).containsExactly(1, 2, 4)
        assertThat(lines(ProseInAssertion(), text)).containsExactly(3)
    }

    @Test
    fun `takes the values of named arguments of an assertion and skips its named message`() {
        val text =
            """
            assertEquals(expected = "The cart holds 3 items and no more.", actual = message(3))
            assertEquals(message = "The cart holds a number of items", expected = 3, actual = count())
            """.trimIndent()

        assertThat(lines(TextSpelledTwice(), text)).containsExactly(1)
    }

    @Test
    fun `finds a text that a test compares with == or !=, also a formatted one`() {
        val text =
            """
            if ("The cart holds %d items and no more.".format(3) != message(3)) fail()
            if (message(3) == "The cart holds 3 items and no more.") done()
            """.trimIndent()

        assertThat(lines(TextSpelledTwice(), text)).containsExactly(1, 2)
    }

    @Test
    fun `reads the values of a testify assertion from its signature, also of its format form`() {
        val files = mapOf("app/cart.go" to "package app\n\nvar closed = errors.New(\"the cart is empty and closed\")\n")
        val text =
            """
            func TestCart(t *testing.T) {
                assert.EqualError(t, Checkout(), "the cart is empty and closed")
                require.EqualErrorf(t, Checkout(), "the cart is empty and closed", "run %d", 1)
                assert.Truef(t, ok, "the cart is empty and closed")
                assert.Errorf(t, Checkout(), "the cart is empty and closed")
                assert.Fail(t, "the cart is empty and closed")
                assert.Panics(t, func() { Close("the cart is empty and closed") })
                assert.HTTPBodyContains(t, h, "GET", "/the cart is empty and closed", nil, "ok")
                assert.HTTPBodyContains(t, h, "GET", "/", nil, "the cart is empty and closed")
                assertCart(t, Checkout(), 3, "the cart is empty and closed")
                assertCart(t, Checkout(), "the cart is empty and closed")
            }
            """.trimIndent()

        assertThat(Detection(root).lines(TextSpelledTwice(), "app/cart_test.go", text, files))
            .containsExactly(2, 3, 9, 11)
    }

    @Test
    fun `reads the values of a Kotlin assertion from its signature, without its message, its code, or its type`() {
        val text =
            """
            assertTrue("The cart holds 3 items and no more.") { full() }
            assertTrue { message(3).contains("items and no more") }
            assertThrows<IllegalStateException>("The cart holds 3 items and no more.") { add(4) }
            assertThrows<IllegalStateException> { parse("The cart holds 3 items and no more.") }
            assertFailsWith(IllegalStateException::class, "The cart holds 3 items and no more.") { add(4) }
            assertEquals(3, count()) { "The cart holds 3 items and no more." }
            assert(full()) { "The cart holds 3 items and no more." }
            assertIs<Cart>(cart, "The cart holds 3 items and no more.")
            assertEquals("The cart holds 3 items and no more.", message(3))
            assertRendered(cart, "a label", "The cart holds 3 items and no more.")
            assertRendered(cart, "The cart holds 3 items and no more.") { "a label" }
            assertRendered(cart) { "The cart holds 3 items and no more." }
            """.trimIndent()

        assertThat(lines(TextSpelledTwice(), text)).containsExactly(2, 9, 11, 12)
    }

    @Test
    fun `reads the values of the assertions of XCTest, node, and unittest from their signatures`() {
        val text = "the cart is empty and closed"
        val swift =
            "XCTAssert(cart.isEmpty, \"$text\")\nXCTAssertThrowsError(try cart.close(\"$text\")) { _ in }\n" +
                "XCTAssertNoThrow(try cart.open(), \"$text\")\nXCTAssertEqual(cart.message, \"$text\")\n"
        val node =
            "assert.fail(\"$text\");\nassert.ok(cart.empty, \"$text\");\n" +
                "assert.throws(() => close(\"$text\"), /closed/);\nassert.equal(cart.message, \"$text\");\n"
        val python =
            "self.assertIsNone(cart.error, \"$text\")\nself.assertRaises(ValueError, close, \"$text\")\n" +
                "self.assertRaisesRegex(ValueError, \"$text\", close)\n" +
                "self.assertEqual(cart.message, \"$text\", \"m\")\n"

        assertThat(
            Detection(root).lines(TextSpelledTwice(), "Tests/CartTests.swift", swift, source("Sources/Cart.swift"))
        ).containsExactly(4)
        assertThat(Detection(root).lines(TextSpelledTwice(), "test/cart.test.ts", node, source("src/cart.ts")))
            .containsExactly(4)
        assertThat(Detection(root).lines(TextSpelledTwice(), "test_cart.py", python, source("shop/cart.py")))
            .containsExactly(3, 4)
    }

    @Test
    fun `compares each literal part of an f-string with the parts of the f-strings of the production code`() {
        val files = mapOf("shop/greeting.py" to "def greet(name):\n    return f\"Hello {name}, welcome to the shop\"\n")
        val text =
            "def test_greet(self):\n" +
                "    self.assertEqual(greet(n), f\"Hello {n}, welcome to the shop\")\n" +
                "    self.assertEqual(greet(n), f\"{n!r}: welcome {{to}} the shop\")\n" +
                "    self.assertTrue(greet(n), f\"Hello {n}, welcome to the shop\")\n"

        assertThat(Detection(root).lines(TextSpelledTwice(), "test_greeting.py", text, files)).containsExactly(2)
    }

    @Test
    fun `quotes the text that the production code spells out as well`() {
        val findings = Detection(root).findings(TextSpelledTwice(), path, asserted, production)

        assertThat(findings.first().message).contains("The cart holds 3 items and no more.")
    }

    @Test
    fun `finds prose in an assertion from a number of words that the production code does not spell out`() {
        val text =
            "assertThat(note).isEqualTo(\"The order ships on the next working day\")\n" +
                "assertThat(message(3)).isEqualTo(\"The cart holds 3 items and no more.\")\n"

        assertThat(lines(ProseInAssertion(), text)).containsExactly(1)
        assertThat(
            lines(ProseInAssertion(), asserted, config = minWords("compares-incidental-prose", 2))
        ).containsExactly(4, 5)
    }

    @Test
    fun `hashes a function from its declaration line to its closing brace`() {
        val kotlin =
            "class Cart {\n    fun totalSum(): Int {\n        return 0\n    }\n\n" +
                "    fun total(items: List<Int>): Int {   \n        return items.sum()\n    }\n}\n"
        val typescript = "import { x } from './x'\n\nexport const apply = async (u: number) => {\n  return u + 1\n}\n"
        val swift = "func apply(_ update: Int) -> Int {\n    return update + 1\n}\n"

        assertThat(hash(cart, kotlin, "total")).isEqualTo("21bd5a434a67")
        assertThat(hash("src/cart.ts", typescript, "apply")).isEqualTo("94a4a1f53925")
        assertThat(hash("Sources/main.swift", swift, "apply(_ update:")).isEqualTo("07db0f5a6d35")
    }

    @Test
    fun `hashes a body whose opening brace stands on the next line`() {
        val typescript = "function total(items: number[])\n{\n  return items.length\n}\n"

        assertThat(hash("src/cart.ts", typescript, "total"))
            .isEqualTo("f74a373fb171")
            .isNotEqualTo(hash("src/cart.ts", typescript.replace("length", "size"), "total"))
    }

    @Test
    fun `has no hash for a function that it cannot find`() {
        assertThat(hash(cart, "fun other() {\n}\n", "total")).isNull()
        assertThat(hash("notes.txt", "fun total() {\n}\n", "total")).isNull()
        assertThat(Follows.hash(context(emptyList()), "src/main/kotlin/Missing.kt", "total")).isNull()
    }

    @Test
    fun `fails when the followed function changed or has no recorded hash of 12 digits`() {
        val files = mapOf(cart to "fun total(): Int {\n    return 1\n}\n")
        val text =
            """
            // code-slop: follows src/main/kotlin/Cart.kt#total
            // code-slop: follows src/main/kotlin/Cart.kt#total sha256:000000000000
            // code-slop: follows src/main/kotlin/Cart.kt#other sha256:000000000000
            // code-slop: follows src/main/kotlin/Cart.kt#total sha256:07b2f56d
            // code-slop: follows src/main/kotlin/Cart.kt#total sha256:07b2f56d916f
            // code-slop: follows src/main/kotlin/Cart.kt#total sha256:07b2f56d916f0
            """.trimIndent()

        assertThat(lines(FollowedFunctionChanged(), text, files)).containsExactly(1, 2, 3, 4, 6)
    }

    @Test
    fun `hashes an expression body up to the next declaration`() {
        fun source(
            other: Int,
            greet: String = "name.uppercase()"
        ) = "fun greet(name: String) = $greet\n\nfun other(): Int {\n    return $other\n}\n"

        val recorded = hash(cart, source(1), "greet")

        assertThat(recorded).isNotNull()
        assertThat(hash(cart, source(2), "greet")).isEqualTo(recorded)
        assertThat(hash(cart, source(1, "name.lowercase()"), "greet")).isNotEqualTo(recorded)
        assertThat(hash(cart, "fun greet(name: String) = name.uppercase()\n", "greet")).isEqualTo(recorded)
    }
}

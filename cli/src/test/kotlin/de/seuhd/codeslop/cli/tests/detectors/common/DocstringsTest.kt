package de.seuhd.codeslop.cli.tests.detectors.common

import de.seuhd.codeslop.cli.tests.detectors.RepositoryScan
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/**
 * `repeats-production-text` compares the tests of Python with the strings of the production code, but not with its
 * docstrings.
 */
class DocstringsTest {
    @TempDir
    lateinit var root: Path

    private val scan by lazy { RepositoryScan(root) }

    private val production =
        """
        "${'"'}"From the cart to the order of the shop."${'"'}"


        def format_total(total):
            r${'"'}""Return the total as a sentence."${'"'}"
            return f"The total is {total}."


        LIMIT = 3
        "The largest count of items in one order."

        NOTE = "the order of the shop with its items"
        MESSAGE = (
            "the cart has no items left"
        )
        ""; "the store opens at nine in the morning"
        """.trimIndent()

    @Test
    fun `leaves the docstrings of the module, a function, and a constant out of the production texts`() {
        val text =
            """
            def test_documents():
                assert intro == "From the cart to the order of the shop."
                assert sentence == "Return the total as a sentence"
                assert limit == "The largest count of items in one order."
                assert note == "the order of the shop with its items"
                assert message == "the cart has no items left"
                assert hours == "the store opens at nine in the morning"
            """.trimIndent()

        assertThat(
            scan.errors(
                "repeats-production-text",
                "tests/test_totals.py",
                text,
                mapOf("shop/totals.py" to production)
            )
        ).containsExactly(5, 6)
    }
}

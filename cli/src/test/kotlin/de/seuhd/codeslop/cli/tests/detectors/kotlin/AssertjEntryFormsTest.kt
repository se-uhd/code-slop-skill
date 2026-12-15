package de.seuhd.codeslop.cli.tests.detectors.kotlin

import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/** The AssertJ entries among the calls of a file, found through their imports, a star import, and soft assertions. */
class AssertjEntryFormsTest {
    private fun entries(text: String): List<String> {
        val file = SourceFile("src/test/kotlin/ATest.kt", Languages.byId("kotlin")!!, text)
        return Assertj.entries(file).map { "${it.line} ${it.simpleName}" }
    }

    @Test
    fun `takes a resolved entry, the BDD style, and a member of a variable after an import of AssertJ`() {
        val text =
            """
            import org.assertj.core.api.Assertions
            import org.assertj.core.api.BDDAssertions
            import org.assertj.core.api.BDDAssertions.then

            Assertions.assertThat(a)
            BDDAssertions.then(b)
            then(c)
            softly.assertThat(d)
            softly.nested.assertThat(e)
            Assertions.within(f)
            assertThat(g)
            softly.assertThat(h, i)
            """.trimIndent()

        assertThat(entries(text)).containsExactly("5 assertThat", "6 then", "7 then", "8 assertThat")
    }

    @Test
    fun `does not take a member of a variable in a file without AssertJ or a helper after a star import`() {
        val plain = "softly.assertThat(d)\nassertThat(g)\n"
        val star = "import org.assertj.core.api.Assertions.*\n\nassertThatStatusIs(r)\nassertThat(g)\n"

        assertThat(entries(plain)).isEmpty()
        assertThat(entries(star)).containsExactly("4 assertThat")
    }
}

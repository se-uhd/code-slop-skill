package de.seuhd.codeslop.models.alloy

import de.seuhd.codeslop.models.renderSvg
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class EndLabelPlacementTest {
    private val crossed =
        """
        <svg><g class="link"><path d="M10,0 C10,20 10,40 10,60" fill="none"/>
        <text x="6" y="34" fill="#000" font-size="13">1</text></g></svg>
        """.trimIndent()

    @Test
    fun `place moves a multiplicity off the edge that crosses it`() {
        assertThat(EndLabelPlacement.hasOverlap(crossed)).isTrue()

        assertThat(EndLabelPlacement.hasOverlap(EndLabelPlacement.place(crossed))).isFalse()
    }

    @Test
    fun `place moves a multiplicity out of a class box`() {
        val inBox =
            """
            <svg><rect x="0" y="20" width="30" height="30" fill="#F1F1F1"/>
            <g class="link"><text x="5" y="35" fill="#000" font-size="13">1</text></g></svg>
            """.trimIndent()

        assertThat(EndLabelPlacement.hasOverlap(inBox)).isTrue()
        assertThat(EndLabelPlacement.hasOverlap(EndLabelPlacement.place(inBox))).isFalse()
    }

    @Test
    fun `place keeps a multiplicity that overlaps nothing`() {
        val free = crossed.replace("x=\"6\"", "x=\"40\"")

        assertThat(EndLabelPlacement.place(free)).isEqualTo(free)
    }

    @Test
    fun `place leaves no multiplicity of a class diagram on an edge, an arrowhead, or a class`() {
        val model =
            """
            abstract sig Text {}
            one sig ShortText extends Text {}
            sig Owner { name: one Text }
            sig Thing { owner: one Owner, friend: lone Thing }
            """.trimIndent()

        val svg = EndLabelPlacement.place(renderSvg(toClassDiagram("Things", model)))

        assertThat(EndLabelPlacement.hasOverlap(svg)).isFalse()
    }

    @Test
    fun `hasOverlap reports an edge within 2 of the box that the text length and the font size give a multiplicity`() {
        val label = """<text x="100" y="100" font-size="10" textLength="8">1</text>"""
        val within =
            listOf(
                "50,90.5,150,90.5",
                "50,104,150,104",
                "98.5,50,98.5,150",
                "109.5,50,109.5,150",
                "50,139,150,39",
                "60,153.5,160,53.5",
                "103,95,105,95,104,97"
            )
        val beyond =
            listOf(
                "50,89.5,150,89.5",
                "50,105,150,105",
                "97.5,50,97.5,150",
                "110.5,50,110.5,150",
                "50,137,150,37",
                "60,155.5,160,55.5"
            )

        assertThat(within.filterNot { EndLabelPlacement.hasOverlap(edge(it, label)) }).isEmpty()
        assertThat(beyond.filter { EndLabelPlacement.hasOverlap(edge(it, label)) }).isEmpty()
    }

    @Test
    fun `without a font size a multiplicity is 13 high, and without a text length the font gives its width`() {
        val label = { attributes: String -> """<text x="100" y="100"$attributes>100..*</text>""" }
        val above = "50,88,150,88"
        val right = "115,50,115,150"

        assertThat(EndLabelPlacement.hasOverlap(edge(above, label(" textLength=\"8\"")))).isTrue()
        assertThat(EndLabelPlacement.hasOverlap(edge(above, label(" font-size=\"10\" textLength=\"8\"")))).isFalse()
        assertThat(EndLabelPlacement.hasOverlap(edge(right, label(" font-size=\"10\"")))).isTrue()
        assertThat(EndLabelPlacement.hasOverlap(edge(right, label(" font-size=\"10\" textLength=\"8\"")))).isFalse()
    }

    @Test
    fun `place moves a multiplicity on a curved edge to the nearest free place`() {
        val arc = """<svg><g class="link"><path d="M50,150 C80,50 120,50 150,150" fill="none"/>"""
        val svg = """$arc<text x="96" y="78" font-size="10" textLength="8">1</text></g></svg>"""

        assertThat(EndLabelPlacement.place(svg))
            .isEqualTo("""$arc<text x="93.929" y="70.273" font-size="10" textLength="8">1</text></g></svg>""")
    }

    @Test
    fun `a curved edge reaches the multiplicity at its end point and nothing beyond it`() {
        val curve = """<svg><g class="link"><path d="M10,0 C10,40 50,60 50,100" fill="none"/>"""
        val label = { y: Int -> """<text x="46" y="$y" font-size="10" textLength="8">1</text>""" }

        assertThat(EndLabelPlacement.hasOverlap("$curve${label(109)}</g></svg>")).isTrue()
        assertThat(EndLabelPlacement.hasOverlap("$curve${label(112)}</g></svg>")).isFalse()
    }

    @Test
    fun `place keeps a multiplicity that has no free place within 40 of it`() {
        val svg =
            """
            <svg><rect x="0" y="0" width="200" height="200" fill="#F1F1F1"/>
            <g class="link"><text x="100" y="100" fill="#000" font-size="13">1</text></g></svg>
            """.trimIndent()

        assertThat(EndLabelPlacement.place(svg)).isEqualTo(svg)
        assertThat(EndLabelPlacement.hasOverlap(svg)).isTrue()
    }

    @Test
    fun `a rect without a numeric position and size is no obstacle`() {
        val svg =
            """
            <svg><rect x="0" y="0" width="100%" height="100%"/><rect x="0" y="0" width="50"/>
            <g class="link"><text x="10" y="20">1</text></g></svg>
            """.trimIndent()

        assertThat(EndLabelPlacement.hasOverlap(svg)).isFalse()
    }

    @Test
    fun `place and hasOverlap leave a label other than a multiplicity on an edge alone`() {
        val svg =
            """
            <svg><g class="link"><polygon points="104,50,104,150"/>
            <text x="100" y="100" font-size="10" textLength="30">owner</text></g></svg>
            """.trimIndent()

        assertThat(EndLabelPlacement.hasOverlap(svg)).isFalse()
        assertThat(EndLabelPlacement.place(svg)).isEqualTo(svg)
    }

    private fun edge(
        points: String,
        label: String
    ) = """<svg><g class="link"><polygon points="$points"/>$label</g></svg>"""
}

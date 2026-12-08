package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.tests.TestFiles
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.nio.file.Path

/** The areas of the adversarial review that the changed files of a review need, by the kind of each file (ADR 016). */
class ReviewAreasTest {
    @TempDir
    lateinit var root: Path

    private val areas by lazy { ReviewAreas(TestFiles(root, Config.EMPTY)) }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            "web/src/cart.test.ts | fixes-at-the-root-cause",
            "fixtures/orders.json | fixes-at-the-root-cause",
            "AGENTS.md | safety-and-security documentation",
            "prompts/review.txt | safety-and-security documentation",
            "Dockerfile | functional-correctness safety-and-security robustness fixes-at-the-root-cause",
            ".github/workflows/release.sh | functional-correctness safety-and-security robustness " +
                "fixes-at-the-root-cause",
            "config/app.toml | functional-correctness safety-and-security robustness fixes-at-the-root-cause",
            "notes.txt | documentation",
            "docs/diagram.svg | documentation",
            "LICENSE | documentation",
            "skills/build/run.py | $ALL",
            "src/app.kt | $ALL"
        ]
    )
    fun `gives a test, an instruction, a configuration, a document, and the code their areas`(
        path: String,
        expected: String
    ) {
        assertThat(areas.of(listOf(path))).containsExactlyElementsOf(expected.split(' '))
    }

    @Test
    fun `joins the areas of the changed files in the order of the catalog`() {
        assertThat(areas.of(listOf("fixtures/orders.json", "docs/guide.md")))
            .containsExactly("documentation", "fixes-at-the-root-cause")
    }

    @Test
    fun `finds an area by its key or its title as a word`() {
        assertThat(ReviewAreas.named("robustness (Robustness)")).containsExactly("robustness")
        assertThat(ReviewAreas.named("Check the safety and security of each change.")).containsExactly(SAFETY)
        assertThat(ReviewAreas.named("the robustness-check script and the architectures")).isEmpty()
    }

    private companion object {
        const val SAFETY = "safety-and-security"
        const val ALL =
            "functional-correctness safety-and-security robustness maintainability-and-readability architecture " +
                "documentation fixes-at-the-root-cause"
    }
}

package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.tests.TestFiles
import de.seuhd.codeslop.cli.util.Glob
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.nio.file.Path

/**
 * The rule categories that the changed files of a review need, by the reviewers of each kind of file (ADR 019), with
 * root cause for every reviewer (ADR 026).
 */
class RuleCategoriesTest {
    @TempDir
    lateinit var root: Path

    private val categories by lazy { RuleCategories(TestFiles(root, Config.EMPTY)) }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            "web/src/cart.test.ts | $TEST",
            "fixtures/orders.json | $TEST_DATA",
            "cli/src/test/resources/go/internal/app/control.go | $TEST_DATA",
            "cli/src/main/kotlin/app/tests/Scanner.kt | $ALL",
            "src/commonMain/kotlin/fixtures/Orders.kt | $ALL",
            "src/main/resources/fixtures/orders.json | $CONFIGURATION",
            "cmd/main/testdata/orders.json | $TEST_DATA",
            "mocks/server.ts | $TEST_DATA",
            "testutil/server.go | $TEST_DATA",
            "spec/support/server.ts | $TEST",
            "spec/fixtures/orders.json | $TEST_DATA",
            "specs/design.md | $DOCUMENT",
            "spec/openapi.yaml | $CONFIGURATION",
            "AGENTS.md | $CONFIGURATION",
            "prompts/review.txt | $DOCUMENT",
            "pkg/AGENTS.md | $CONFIGURATION",
            "CLAUDE.md | $DOCUMENT",
            "Dockerfile | $CONFIGURATION",
            ".github/workflows/release.sh | $CONFIGURATION",
            "config/app.toml | $CONFIGURATION",
            "notes.txt | $DOCUMENT",
            "docs/diagram.svg | $DOCUMENT",
            "docs/limits.yml | $CONFIGURATION",
            "docs/images/diagram.svg | $DOCUMENT",
            "doc/build.sh | $DOCUMENT",
            "doc/limits.yml | $CONFIGURATION",
            "src/docs/diagram.svg | $ALL",
            "LICENSE | $DOCUMENT",
            "LICENSE-MIT | $DOCUMENT",
            "scripts/CHANGELOG-release.sh | $ALL",
            "src/main/kotlin/LICENSEHeader.kt | $ALL",
            "CMakeLists.txt | $CONFIGURATION",
            "src/CMakeLists.txt | $CONFIGURATION",
            "requirements.txt | $CONFIGURATION_AND_DOCUMENTATION",
            "requirements-dev.txt | $CONFIGURATION_AND_DOCUMENTATION",
            "test-requirements.txt | $CONFIGURATION_AND_DOCUMENTATION",
            "dev_requirements.in | $CONFIGURATION",
            "docs/requirements.txt | $CONFIGURATION_AND_DOCUMENTATION",
            "docs/requirements.md | $DOCUMENT",
            "docs/requirements.in.md | $DOCUMENT",
            "src/Makefile.in | $ALL",
            "requirements/edx/dev.in | $CONFIGURATION",
            "requirements-dev.in | $CONFIGURATION",
            "docs/x.requirements.in | $CONFIGURATION",
            "docs/x.requirements.txt | $CONFIGURATION_AND_DOCUMENTATION",
            "docs/DockerfileGuide.md | $DOCUMENT",
            "docs/Dockerfile.dev.md | $CONFIGURATION_AND_DOCUMENTATION",
            "requirements.txt.bak | $ALL",
            "requirements/base.txt | $CONFIGURATION_AND_DOCUMENTATION",
            "requirements/edx/base.txt | $CONFIGURATION_AND_DOCUMENTATION",
            "requirements/README.md | $DOCUMENT",
            "docs/user-requirements.txt | $CONFIGURATION_AND_DOCUMENTATION",
            "docs/myrequirements.txt | $DOCUMENT",
            "docs/requirementsfoo.txt | $DOCUMENT",
            "docs/requirements/dev.in | $CONFIGURATION",
            "Containerfile | $CONFIGURATION",
            "docs/.tool-versions | $CONFIGURATION",
            "deploy/app.Dockerfile | $CONFIGURATION",
            "docs/Dockerfile.md | $CONFIGURATION_AND_DOCUMENTATION",
            "docs/images/Dockerfile.svg | $CONFIGURATION_AND_DOCUMENTATION",
            "docs/Containerfile.ubi | $CONFIGURATION_AND_DOCUMENTATION",
            "docs/app.Dockerfile.prod | $DOCUMENT",
            "docs/x.containerfile | $CONFIGURATION",
            "src/Dockerfile.kt | $ALL",
            "src/MyGemfile | $ALL",
            "docs/docker-compose.md | $DOCUMENT",
            "src/Dockerfile.java | $ALL",
            "src/docker-compose.ts | $ALL",
            "docker-compose.override.yml | $CONFIGURATION",
            "docs/software-requirements.md | $DOCUMENT",
            "src/requirements.py | $ALL",
            "src/check_requirements.py | $ALL",
            "docker/Dockerfile.dev | $ALL",
            "src/DockerfileParser.kt | $ALL",
            "Gemfile | $CONFIGURATION",
            "docs/Gemfile | $CONFIGURATION",
            "docs/Pipfile | $CONFIGURATION",
            "docs/go.mod | $CONFIGURATION",
            "docs/go.sum | $CONFIGURATION",
            "docs/.npmrc | $CONFIGURATION",
            "docs/.yarnrc | $CONFIGURATION",
            "docs/bun.lockb | $CONFIGURATION",
            "Makefile | $ALL",
            "docs/Makefile | $DOCUMENT",
            "docs/conf.py | $DOCUMENT",
            "skills/build/run.py | $ALL",
            "src/app.kt | $ALL"
        ]
    )
    fun `gives a test, test data, an instruction, a configuration, a document, and code their rule categories`(
        path: String,
        expected: String
    ) {
        assertThat(categories.of(listOf(path))).containsExactlyElementsOf(expected.split(' '))
    }

    @Test
    fun `joins the rule categories of the changed files in the order of the rule sets`() {
        assertThat(categories.of(listOf("docs/guide.md", "fixtures/orders.json")))
            .containsExactlyElementsOf("functional-correctness robustness $DOCUMENT $TESTS".split(' '))
    }

    @Test
    fun `counts a helper below a test directory as a test, and a document or a configuration below spec by its kind`() {
        val paths = listOf("mocks/server.ts", "spec/support/server.ts", "specs/design.md", "spec/openapi.yaml")

        assertThat(paths.map(categories::isTest)).containsExactly(true, true, false, false)
    }

    @Test
    fun `gives the files of the configured instructions the rule categories of an instruction for an agent`() {
        val configured = RuleCategories(TestFiles(root, Config.EMPTY), listOf(Glob("CLAUDE.md"), Glob("prompts/**")))

        val paths = listOf("CLAUDE.md", "prompts/review.txt", "AGENTS.md")

        assertThat(paths.map { configured.of(listOf(it)).joinToString(" ") })
            .containsExactly(CONFIGURATION, CONFIGURATION, DOCUMENT)
    }

    private companion object {
        const val TESTS = "tests"
        const val TEST = "functional-correctness robustness root-cause $TESTS"
        const val CONFIGURATION = "functional-correctness security robustness root-cause"
        const val DOCUMENT = "maintainability architecture documentation root-cause"
        const val TEST_DATA = "functional-correctness robustness $DOCUMENT $TESTS"
        const val CONFIGURATION_AND_DOCUMENTATION = "functional-correctness security robustness $DOCUMENT"
        const val ALL = "$CONFIGURATION_AND_DOCUMENTATION $TESTS"
    }
}

package de.seuhd.codeslop.cli.catalog

import de.seuhd.codeslop.cli.config.Config
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource
import java.nio.file.Files
import java.nio.file.Path

/**
 * The rows of `configured` of each tool in `[[native]]` (ADR 022), each with a file as a repository that runs the tool
 * holds it. The table of files does not come from the profiles, so a row that names a wrong file fails its case.
 */
class ConfiguredRowsTest {
    @TempDir
    lateinit var root: Path

    /** A file that shows that a repository runs [tool], with the [profiles] that name the tool for the file. */
    data class Case(
        val profiles: List<String>,
        val tool: String,
        val path: String,
        val text: String
    ) {
        override fun toString(): String = "$tool in $path"
    }

    private fun write(files: Map<String, String>) {
        files.forEach { [path, text] ->
            Files.createDirectories(root.resolve(path).parent)
            Files.writeString(root.resolve(path), text)
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    fun `a file as a repository holds it shows that the repository runs the tool`(case: Case) {
        write(case.profiles.map(TRIGGERS::getValue).reduce(Map<String, String>::plus) + (case.path to case.text))

        val tools = ToolSuggestions(root, Config.EMPTY).tools.filter { it.name == case.tool }

        assertThat(tools.map { it.profile }).containsExactlyInAnyOrderElementsOf(case.profiles)
        assertThat(tools).allMatch { it.runs }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("profiles")
    fun `the files that make a profile apply show only the tools that their own row names`(profile: String) {
        write(TRIGGERS.getValue(profile))

        val running = ToolSuggestions(root, Config.EMPTY).tools.filter { it.profile == profile && it.runs }

        assertThat(running.map { it.name }).containsExactlyElementsOf(listOfNotNull(SELF[profile]))
    }

    @Test
    fun `the table holds one case for each row of configured of each tool of the profiles in the jar`() {
        val rows =
            Profile.bundled.flatMap { profile ->
                profile.config.tables("native").flatMap { native ->
                    native.tables("configured").map { profile.id to native.string("tool") }
                }
            }
        val covered = CASES.flatMap { case -> case.profiles.map { it to case.tool } }

        assertThat(covered.groupingBy { it }.eachCount()).isEqualTo(rows.groupingBy { it }.eachCount())
    }

    companion object {
        private const val DISCOVERY = "junit.platform.discovery.issue.severity.critical"
        private const val WORKFLOW =
            "jobs:\n  check:\n    runs-on: ubuntu-24.04\n    steps:\n      - uses: actions/checkout@v4\n"
        private const val KOTLIN_TEST =
            "import org.junit.jupiter.api.Test\nimport org.mockito.Mockito.mock\n" +
                "import org.springframework.boot.test.context.SpringBootTest\n\n@SpringBootTest\nclass CartTest {\n" +
                "    @Test\n    fun adds() {\n        mock(Runnable::class.java)\n    }\n}\n"
        private val KOTLIN = listOf("kotlin/junit5", "kotlin/jvm", "kotlin/mockito", "kotlin/spring-boot-test")

        private val TRIGGERS =
            mapOf(
                "go/testing" to
                    mapOf("cart_test.go" to "package cart\n\nimport \"testing\"\n\nfunc TestAdd(t *testing.T) {}\n"),
                "dockerfile/comments" to mapOf("Dockerfile" to "FROM debian:12.11\n"),
                "shell/bats" to
                    mapOf("test/cart.bats" to "#!/usr/bin/env bats\n\n@test \"adds an item\" {\n  run true\n}\n"),
                "markdown/linters" to mapOf("README.md" to "# Cart\n"),
                "typescript/comments" to mapOf("src/cart.ts" to "export const items: string[] = [];\n"),
                "typescript/vitest" to
                    mapOf(
                        "package.json" to "{ \"devDependencies\": { \"vitest\": \"3.2.4\" } }\n",
                        "src/cart.test.ts" to
                            "import { expect, test } from \"vitest\";\n\n" +
                            "test(\"adds\", () => {\n  expect(1).toBe(1);\n});\n"
                    ),
                "typescript/node-test" to
                    mapOf(
                        "test/cart.test.ts" to
                            "import test from \"node:test\";\nimport assert from \"node:assert\";\n\n" +
                            "test(\"adds\", () => {\n  assert.equal(1, 1);\n});\n"
                    ),
                "typescript/playwright" to
                    mapOf(
                        "tests/cart.spec.ts" to
                            "import { expect, test } from \"@playwright/test\";\n\n" +
                            "test(\"adds\", async ({ page }) => {\n  await expect(page).toHaveTitle(\"Cart\");\n});\n"
                    ),
                "typescript/jest" to
                    mapOf(
                        "package.json" to "{ \"devDependencies\": { \"jest\": \"30.0.5\" } }\n",
                        "src/cart.test.ts" to
                            "import { expect, test } from \"@jest/globals\";\n\n" +
                            "test(\"adds\", () => {\n  expect(1).toBe(1);\n});\n"
                    )
            ) + KOTLIN.associateWith { mapOf("src/test/kotlin/CartTest.kt" to KOTLIN_TEST) }

        private val SELF = mapOf("go/testing" to "go vet", "shell/bats" to "bats-core")

        private fun case(
            profile: String,
            tool: String,
            path: String,
            text: String
        ) = Case(listOf(profile), tool, path, text)

        private fun self(
            profile: String,
            tool: String,
            path: String
        ) = case(profile, tool, path, TRIGGERS.getValue(profile).getValue(path))

        private val CASES =
            listOf(
                self("go/testing", "go vet", "cart_test.go"),
                case("dockerfile/comments", "hadolint", ".hadolint.yaml", "ignored:\n  - DL3008\n"),
                case("dockerfile/comments", "hadolint", ".hadolint.yml", "failure-threshold: warning\n"),
                case("dockerfile/comments", "hadolint", "mise.toml", "[tools]\nhadolint = \"2.12.0\"\n"),
                case(
                    "dockerfile/comments",
                    "hadolint",
                    ".github/workflows/lint.yml",
                    "$WORKFLOW      - run: hadolint Dockerfile\n"
                ),
                case("shell/bats", "ShellCheck", ".shellcheckrc", "disable=SC1091\n"),
                case("shell/bats", "ShellCheck", "mise.toml", "[tools]\nshellcheck = \"0.10.0\"\n"),
                case(
                    "shell/bats",
                    "ShellCheck",
                    ".github/workflows/lint.yml",
                    "$WORKFLOW      - run: shellcheck bin/*.sh\n"
                ),
                self("shell/bats", "bats-core", "test/cart.bats"),
                case(
                    "markdown/linters",
                    "markdownlint-cli2",
                    ".markdownlint-cli2.yaml",
                    "config:\n  MD013:\n    line_length: 120\n"
                ),
                case(
                    "markdown/linters",
                    "markdownlint-cli2",
                    ".markdownlint-cli2.jsonc",
                    "{ \"config\": { \"MD013\": false } }\n"
                ),
                case(
                    "markdown/linters",
                    "markdownlint-cli2",
                    ".markdownlint-cli2.cjs",
                    "module.exports = { config: { MD013: false } };\n"
                ),
                case("markdown/linters", "markdownlint-cli2", ".markdownlint.yaml", "MD013:\n  line_length: 120\n"),
                case(
                    "markdown/linters",
                    "markdownlint-cli2",
                    ".markdownlint.json",
                    "{ \"MD013\": { \"line_length\": 120 } }\n"
                ),
                case(
                    "markdown/linters",
                    "markdownlint-cli2",
                    "package.json",
                    "{ \"devDependencies\": { \"markdownlint-cli2\": \"0.18.1\" } }\n"
                ),
                case(
                    "markdown/linters",
                    "PyMarkdown",
                    ".pymarkdown",
                    "{ \"plugins\": { \"md013\": { \"line_length\": 120 } } }\n"
                ),
                case(
                    "markdown/linters",
                    "PyMarkdown",
                    ".pymarkdown.json",
                    "{ \"plugins\": { \"md013\": { \"enabled\": false } } }\n"
                ),
                case(
                    "markdown/linters",
                    "PyMarkdown",
                    ".pymarkdown.yaml",
                    "plugins:\n  md013:\n    line_length: 120\n"
                ),
                case(
                    "markdown/linters",
                    "PyMarkdown",
                    "pyproject.toml",
                    "[tool.pymarkdown]\nplugins.md013.line_length = 120\n"
                ),
                case(
                    "markdown/linters",
                    "PyMarkdown",
                    ".pre-commit-config.yaml",
                    "repos:\n  - repo: https://github.com/jackdewinter/pymarkdown\n    rev: v0.9.30\n" +
                        "    hooks:\n      - id: pymarkdown\n"
                ),
                case("markdown/linters", "Vale", ".vale.ini", "StylesPath = styles\n\n[*.md]\nBasedOnStyles = Vale\n"),
                case("markdown/linters", "Vale", "_vale.ini", "StylesPath = styles\nMinAlertLevel = error\n"),
                case("markdown/linters", "Vale", "vale.ini", "StylesPath = styles\n"),
                case("markdown/linters", "Vale", ".config/vale.ini", "StylesPath = ../styles\n"),
                case("typescript/comments", "npm", ".github/workflows/ci.yml", "$WORKFLOW      - run: npm ci\n"),
                case("typescript/comments", "npm", "Makefile", "install:\n\tnpm ci\n"),
                case("typescript/comments", "npm", "mise.toml", "[tasks.install]\nrun = \"npm ci\"\n"),
                case("typescript/comments", "npm", "bin/setup.sh", "#!/bin/sh\nset -eu\nnpm ci\n"),
                case(
                    "typescript/vitest",
                    "@vitest/eslint-plugin",
                    "package.json",
                    "{ \"devDependencies\": { \"vitest\": \"3.2.4\", \"@vitest/eslint-plugin\": \"1.3.4\" } }\n"
                ),
                case(
                    "typescript/vitest",
                    "typescript-eslint",
                    "package.json",
                    "{ \"devDependencies\": { \"vitest\": \"3.2.4\", \"typescript-eslint\": \"8.38.0\" } }\n"
                ),
                case(
                    "typescript/node-test",
                    "Node.js",
                    "package.json",
                    "{ \"scripts\": { \"test\": \"node --test --test-forbid-only\" } }\n"
                ),
                case(
                    "typescript/node-test",
                    "Node.js",
                    ".github/workflows/ci.yml",
                    "$WORKFLOW      - run: node --test --test-forbid-only\n"
                ),
                case(
                    "typescript/node-test",
                    "typescript-eslint",
                    "package.json",
                    "{ \"devDependencies\": { \"@typescript-eslint/eslint-plugin\": \"8.38.0\" } }\n"
                ),
                case(
                    "typescript/playwright",
                    "eslint-plugin-playwright",
                    "package.json",
                    "{ \"devDependencies\": " +
                        "{ \"@playwright/test\": \"1.54.1\", \"eslint-plugin-playwright\": \"2.2.0\" } }\n"
                ),
                case(
                    "typescript/playwright",
                    "playwright.config",
                    "playwright.config.ts",
                    "import { defineConfig } from \"@playwright/test\";\n\n" +
                        "export default defineConfig({ forbidOnly: !!process.env.CI });\n"
                ),
                case(
                    "typescript/jest",
                    "eslint-plugin-jest",
                    "package.json",
                    "{ \"devDependencies\": { \"jest\": \"30.0.5\", \"eslint-plugin-jest\": \"29.0.1\" } }\n"
                ),
                case(
                    "typescript/jest",
                    "typescript-eslint",
                    "package.json",
                    "{ \"devDependencies\": { \"jest\": \"30.0.5\", \"typescript-eslint\": \"8.38.0\" } }\n"
                ),
                Case(KOTLIN, "detekt", "config/detekt/detekt.yml", "build:\n  maxIssues: 0\n"),
                Case(KOTLIN, "detekt", "detekt.yaml", "style:\n  MagicNumber:\n    active: false\n"),
                Case(
                    KOTLIN,
                    "detekt",
                    "build.gradle.kts",
                    "plugins {\n    id(\"dev.detekt\") version \"2.0.0-alpha.1\"\n}\n"
                ),
                case(
                    "kotlin/junit5",
                    "JUnit Platform",
                    "src/test/resources/junit-platform.properties",
                    "$DISCOVERY=INFO\n"
                ),
                case(
                    "kotlin/junit5",
                    "JUnit Platform",
                    "build.gradle.kts",
                    "tasks.test {\n    systemProperty(\"$DISCOVERY\", \"INFO\")\n}\n"
                ),
                case(
                    "kotlin/junit5",
                    "JUnit Platform",
                    "build.gradle",
                    "test {\n    systemProperty '$DISCOVERY', 'INFO'\n}\n"
                ),
                case(
                    "kotlin/junit5",
                    "JUnit Platform",
                    "pom.xml",
                    "<configurationParameters>$DISCOVERY = INFO</configurationParameters>\n"
                )
            )

        @JvmStatic
        fun cases(): List<Case> = CASES

        @JvmStatic
        fun profiles(): List<String> = TRIGGERS.keys.sorted()
    }
}

package de.seuhd.codeslop.cli.checks.comments

import de.seuhd.codeslop.cli.check.CheckRequest
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.CheckTarget
import de.seuhd.codeslop.cli.checks.CommentCheck
import de.seuhd.codeslop.cli.checks.testing.GitRepository
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.nio.file.Path

/** Tool directives that the comment profiles and `[comments] directives` list do not count as comments. */
class DirectivesTest {
    @TempDir
    private lateinit var dir: Path

    private fun result(
        files: Map<String, String>,
        toml: String
    ): CheckResult {
        val repository = GitRepository.init(dir.resolve("repo"))
        files.forEach { [path, text] -> repository.write(path, text) }
        return CommentCheck().check(
            CheckRequest(repository.root, Config(Toml.parse(toml)), CheckTarget.Files(emptyList()))
        )
    }

    private fun lines(
        files: Map<String, String>,
        toml: String
    ): List<String> = result(files, toml).issues.map { "${it.path}:${it.line}" }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            "python|a.py|# pylint: disable=invalid-name",
            "python|a.py|# fmt: off",
            "python|a.py|# isort: skip_file",
            "python|a.py|# mypy: ignore-errors",
            "python|a.py|# pyright: basic",
            "python|a.py|# ruff: noqa: E501",
            "python|a.py|# nosec B101",
            "python|a.py|# coding: utf-8",
            "python|a.py|# vim: set fileencoding=utf-8 :",
            "go|a.go|//go:build linux",
            "go|a.go|// +build linux",
            "go|a.go|//nolint:errcheck",
            "go|a.go|//revive:disable:unused-parameter",
            "go|a.go|// #nosec G101",
            "typescript|a.ts|/* eslint no-console: off */",
            "typescript|a.ts|// biome-ignore lint/style: the API needs it",
            "typescript|a.ts|/* istanbul ignore next */",
            "typescript|a.ts|/* c8 ignore next */",
            "typescript|a.ts|// deno-lint-ignore no-explicit-any",
            "typescript|a.ts|//# sourceMappingURL=a.js.map",
            "swift|a.swift|// swift-format-ignore",
            "swift|a.swift|// swiftformat:disable all",
            "swift|a.swift|// periphery:ignore",
            "kotlin|a.kt|// @formatter:off",
            "kotlin|a.kt|//region Parsing",
            "kotlin|a.kt|/* ktlint-disable no-multi-spaces */",
            "swift|a.swift|/* swiftlint:disable all */",
            "lua|a.lua|--@diagnostic disable-next-line: undefined-global",
            "lua|a.lua|-- stylua: ignore",
            "shell|a.sh|# bats test_tags=slow"
        ]
    )
    fun `a directive of a common tool is no comment of comment-is-a-reference`(
        language: String,
        path: String,
        directive: String
    ) {
        val code = "a\n$directive\nx\n\n${PLAIN.getValue(language)}\ny\n"

        assertThat(lines(mapOf(path to code), "[comments]\nlanguages = [\"$language\"]\n")).containsExactly("$path:5")
    }

    @Test
    fun `a directive with the marker of a doc comment is no line of the doc comment below it`() {
        val directive = "---@diagnostic disable-next-line: undefined-global"
        val code = "$directive\n--- One.\n--- Two.\nx = 1\n\n--- One.\n--- Two.\n--- Three.\ny = 2\n"

        val result = result(mapOf("a.lua" to code), "[comments]\nlanguages = [\"lua\"]\nmax-doc-lines = 2\n")

        assertThat(result.issues.map { "${it.path}:${it.line} ${it.kind}" })
            .containsExactly("a.lua:6 long-doc-comment")
    }

    @Test
    fun `a trailing directive after code is no comment either`() {
        val code = "import os  # pylint: disable=unused-import\nx = eval(y)  # nosec\n# A plain comment.\nz = 1\n"

        assertThat(lines(mapOf("a.py" to code), "[comments]\nlanguages = [\"python\"]\n")).containsExactly("a.py:3")
    }

    @Test
    fun `the patterns of comments directives join those of the profile`() {
        val code = "# tool: skip\nx = 1\n\n# The cache, the copy.\ny = 2\n# tool: off\nz = 3\n"
        val toml = "[comments]\nlanguages = [\"python\"]\ndirectives = ['^#\\s?tool:']\n"

        assertThat(lines(mapOf("a.py" to code), toml)).containsExactly("a.py:4")
    }

    @Test
    fun `a pattern of comments directives that is no regular expression is a failure of the check`() {
        val result = result(mapOf("a.py" to "x = 1\n"), "[comments]\nlanguages = [\"python\"]\ndirectives = ['(']\n")

        assertThat(result.exitCode).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(result.failures.single()).startsWith("[invalid-setting] ")
    }

    private companion object {
        val PLAIN =
            mapOf(
                "python" to "# A plain comment.",
                "go" to "// A plain comment.",
                "typescript" to "// A plain comment.",
                "swift" to "// A plain comment.",
                "kotlin" to "// A plain comment.",
                "lua" to "-- A plain comment.",
                "shell" to "# A plain comment."
            )
    }
}

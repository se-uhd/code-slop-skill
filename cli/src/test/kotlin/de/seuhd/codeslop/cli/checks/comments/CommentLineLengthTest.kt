package de.seuhd.codeslop.cli.checks.comments

import de.seuhd.codeslop.cli.Cli
import de.seuhd.codeslop.cli.Terminal
import de.seuhd.codeslop.cli.check.CheckRequest
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.CheckTarget
import de.seuhd.codeslop.cli.checks.CommentCheck
import de.seuhd.codeslop.cli.checks.testing.GitRepository
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.ConfigException
import de.seuhd.codeslop.cli.config.Toml
import de.seuhd.codeslop.cli.support.OutputRows
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Path

/**
 * `short-comment-lines` reports each line with a comment that is longer than `[comments] max-line-length`, in the
 * languages of `[comments] languages`. Without a maximum, it reports nothing.
 */
class CommentLineLengthTest {
    @TempDir
    private lateinit var dir: Path

    private fun result(
        toml: String,
        vararg files: Pair<String, String>
    ): CheckResult {
        val repository = GitRepository.init(dir.resolve("repo"))
        files.forEach { [path, text] -> repository.write(path, text) }
        return CommentCheck().check(
            CheckRequest(repository.root, Config(Toml.parse(toml)), CheckTarget.Files(emptyList()))
        )
    }

    private fun long(
        toml: String,
        vararg files: Pair<String, String>
    ): List<String> =
        result(toml, *files)
            .issues
            .filter { it.kind == KIND }
            .map { "${it.path}:${it.line}" }

    @Test
    fun `without a maximum, a long comment passes, and with one, each longer line fails`() {
        val script =
            "#!/bin/sh\n# one two three four five six seven eight nine\n# one two three four five six seven eigh\nx=1\n"
        val toml = "# one two three four five six seven eight nine\nkey = 1\n"
        val unlimited = result(LANGUAGES, "a.sh" to script, "b.toml" to toml)

        assertThat(unlimited.failures).isEmpty()
        assertThat(unlimited.issues.map { it.kind }).doesNotContain(KIND)
        assertThat(long(LIMITED, "a.sh" to script, "b.toml" to toml)).containsExactly("a.sh:2")
    }

    @Test
    fun `a line counts its code points, its indentation, and the code before the comment`() {
        val script =
            "#!/bin/sh\n# one two three four five six seven ${SURROGATE_PAIR_LETTER.repeat(4)}\n" +
                "x=100 # one two three four five six seven\n" +
                "f() {\n    # one two three four five six seven ten\n    :\n}\n"

        assertThat(long(LIMITED, "a.sh" to script)).containsExactly("a.sh:3", "a.sh:5")
    }

    @Test
    fun `a directive, a link, and the start of an external reference pass, and a longer reference fails`() {
        val script =
            "#!/bin/sh\n# shellcheck disable=SC2034,SC2154 # the variables of the sourced file\nx=1\n\n" +
                "# https://example.org/a/very/long/path/to/a/page\n\n" +
                "# External: https://example.org/limits/of/the/api reason\n\ny=2\n" +
                "# External: https://example.org/limits/of/the/api reason and more\n\nz=3\n"

        assertThat(long(LIMITED, "a.sh" to script)).containsExactly("a.sh:10")
    }

    @Test
    fun `the start of a reference to an external constraint has the prefix of the repository`() {
        val script =
            "#!/bin/sh\nx=1\n# Constraint: https://example.org/limits/of/the/api reason\n\ny=2\n" +
                "# External: https://example.org/limits/of/the/api reason\n\nz=3\n"

        val defaults = long(LIMITED, "a.sh" to script)
        val constraint = long(LIMITED + "external-prefix = \"Constraint: \"\n", "a.sh" to script)

        assertThat(defaults).containsExactly("a.sh:3")
        assertThat(constraint).containsExactly("a.sh:6")
    }

    @Test
    fun `a suppression comment exempts the lines of its comment`() {
        val script =
            "#!/bin/sh\nx=1\n# code-slop: allow $RULE the table of the ports stays whole\n#\n" +
                "# port  service  notes of the port in a table\n# port  service  notes of the port in a table\n" +
                "y=2\n# one two three four five six seven eight nine\nz=3\n"

        assertThat(long(LIMITED, "a.sh" to script)).containsExactly("a.sh:8")
    }

    @Test
    fun `a doc comment has the maximum, and a comment of a program in a string is text of the string`() {
        val script =
            "#!/bin/sh\n# Prints the second field of each line of a file.\nsecond() {\n    awk '\n" +
                $$"        # the second field of each line of a file\n        { print $2 }\n    ' \"$1\"\n}\n"

        assertThat(long(LIMITED, "a.sh" to script)).containsExactly("a.sh:2")
    }

    @Test
    fun `a block comment counts its lines from the line that opens it, and a license notice passes`() {
        val code = "/**\n * one two three four five six seven eight nine\n */\nconst a = 1;\n"
        val license = "# Copyright 2026 The Authors of the tool with a long line\n# SPDX-License-Identifier: MIT\nx=1\n"

        assertThat(long(LIMITED, "a.ts" to code, "b.sh" to license)).containsExactly("a.ts:2")
    }

    @Test
    fun `a line with several comments gives one finding`() {
        val code = "call(/* force = */ true, /* retries = */ 3); // see the note\n"

        assertThat(long(LIMITED, "a.ts" to code)).containsExactly("a.ts:1")
    }

    @Test
    fun `each line has its own text, also in two doc comments on consecutive lines`() {
        val code = "/** One. */\n/**\n * one two three four five six seven eight nine\n */\nconst a = 1;\n"
        val link =
            "/** The limit. */\n/**\n * https://example.com/a/very/long/path/that/is/long\n * and two words\n */\n" +
                "const b = 2;\n"

        assertThat(long(LIMITED, "a.ts" to code, "b.ts" to link)).containsExactly("a.ts:3")
    }

    @Test
    fun `a line counts its characters without the carriage return of its line end`() {
        val script =
            "#!/bin/sh\r\n# one two three four five six seven eigh\r\n" +
                "# one two three four five six seven eight\r\nx=1\r\n"

        assertThat(long(LIMITED, "a.sh" to script)).containsExactly("a.sh:3")
    }

    @Test
    fun `after code, a link and the start of a reference fail, and a later line of the comment does not`() {
        val script =
            "#!/bin/sh\nx=1 # https://example.org/a/very/long/path/to/a/page\n" +
                "z=3 # External: https://example.org/limits/of/the/api reason\n"
        val code =
            "const z = compute(1, 2, 3); // https://example.com/a/b/c/d\n" +
                "const y = 2; /* a link\n * https://example.org/a/very/long/path/to/a/page\n */\n"

        assertThat(long(LIMITED, "a.sh" to script, "b.ts" to code)).containsExactly("a.sh:2", "a.sh:3", "b.ts:1")
    }

    @Test
    fun `a directive after code passes, also the version after the commit of a pinned action`() {
        val action = "actions/upload-artifact@cf430e030ddbb5b0abf93d22962f4752f3646cd9 # v7.0.2"
        val workflow =
            "on:\n  workflow_run: # zizmor: ignore[dangerous-triggers] runs the file and script of main\n" +
                "jobs:\n  build:\n    steps:\n      - uses: $action\n      - uses: $action of the action\n" +
                "management: # https://docs.spring.io/spring-boot/reference/actuator/endpoints.html\n"
        val script =
            "#!/bin/sh\nexport LONG_NAME_OF_A_SETTING=1 # shellcheck disable=SC2034,SC2154,SC2155,SC2329,SC2016\n"
        val code =
            "const value = compute(first, second, third); // eslint-disable-line @typescript-eslint/no-unused-vars\n"
        val toml =
            "[comments]\nlanguages = [\"shell\", \"typescript\", \"yaml\"]\nmax-line-length = 80\nrules = [\"$RULE\"]\n"

        assertThat(long(toml, "build.yml" to workflow, "a.sh" to script, "b.ts" to code))
            .containsExactly("build.yml:7", "build.yml:8")
    }

    @Test
    fun `a marker of one word passes after code, where its tool reads it, and a link after code fails`() {
        val workflow =
            "jobs:\n  build:\n    steps:\n" +
                "      - uses: actions/checkout@11bd71901bbe5b1630ceea73d27597364c9af683 # v4\n" +
                "      - uses: actions/setup-java@c5195efecf7bdfc987ee8bae7a71cb8b11521c00 # tag=v4.2.3\n"
        val code =
            "export const registryOfAllTheThings = /* @__PURE__ */ createRegistry();\n" +
                "export const theLongValueOfTheTest = \"only a long value of a test\"; // gitleaks:allow\n" +
                "export const theCheckedResultOfIt = compute(1, 2, 3, 4, 5); // NOSONAR\n" +
                "export const theResultOfTheCall = compute(1, 2, 3); // https://example.org/a/b\n"
        val script = "#!/bin/sh\nexport THE_LONG_VALUE_OF_THE_TEST=\"only a long value of a test\" # gitleaks:allow\n"
        val toml =
            "[comments]\nlanguages = [\"shell\", \"typescript\", \"yaml\"]\nmax-line-length = 60\nrules = [\"$RULE\"]\n"

        assertThat(long(toml, "ci.yml" to workflow, "a.ts" to code, "a.sh" to script)).containsExactly("a.ts:4")
    }

    @Test
    fun `the start of a reference with a second link and a word after the first word fails`() {
        val script =
            "#!/bin/sh\nx=1\n" +
                "# External: https://example.org/a see https://example.org/very/long/path/of/the/manual here\n\ny=2\n"

        assertThat(long(LIMITED, "a.sh" to script)).containsExactly("a.sh:3")
    }

    @Test
    fun `only the first line of a reference to an external constraint passes, where the repository takes them`() {
        val later =
            "#!/bin/sh\nx=1\n# The client keeps the limits.\n# External: https://example.org/limits/of/the/api reason\n"
        val first = "#!/bin/sh\nx=1\n# External: https://example.org/limits/of/the/api reason\n\ny=2\n"
        val doc = "#!/bin/sh\nx=1\n# External: https://example.org/limits/of/the/api reason\ny=2\n"
        val files = arrayOf("a.sh" to later, "b.sh" to first, "c.sh" to doc)

        assertThat(long(LIMITED, *files)).containsExactly("a.sh:4", "c.sh:3")
        assertThat(long(LIMITED + "references = [\"adr\"]\n", *files)).containsExactly("a.sh:4", "b.sh:3", "c.sh:3")
    }

    @ParameterizedTest
    @ValueSource(strings = ["\"40\"", "-5", "0"])
    fun `a maximum of the wrong type or below 1 is a problem of the configuration that names the key`(value: String) {
        val script = "#!/bin/sh\n# one two three four five six seven eight nine\nx=1\n"

        assertThatThrownBy { result("${LANGUAGES}max-line-length = $value\n", "a.sh" to script) }
            .isInstanceOf(ConfigException::class.java)
            .hasMessageStartingWith("[comments] max-line-length ")
    }

    @ParameterizedTest
    @ValueSource(strings = ["max-reference-lines", "max-doc-lines", "max-package-lines", "max-line-length"])
    fun `each maximum of the comment rules is at least 1`(key: String) {
        assertThat(CommentPolicy.from(Config(mapOf(key to 1L))).problems()).isEmpty()
        assertThatThrownBy { CommentPolicy.from(Config(mapOf(key to 0L))) }
            .isInstanceOf(ConfigException::class.java)
            .hasMessageStartingWith("[comments] $key ")
    }

    @Test
    fun `check-comments fails on a maximum of the wrong type and names the key`() {
        val repository = GitRepository.init(dir.resolve("repo"))
        repository.write("code-slop.toml", "${LANGUAGES}max-line-length = \"40\"\n")
        repository.write("a.sh", "#!/bin/sh\n# one two three four five six seven eight nine\nx=1\n")
        val err = ByteArrayOutputStream()
        val terminal =
            Terminal(PrintStream(ByteArrayOutputStream()), PrintStream(err), dir, ByteArrayInputStream(byteArrayOf()))

        val exit = Cli(terminal).run(listOf("check-comments", "--root", repository.root.toString()))

        assertThat(exit).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(OutputRows.kinds(err.toString())).containsExactly("invalid-setting")
        assertThat(err.toString()).contains("[comments] max-line-length")
    }

    @Test
    fun `a table that names the rule needs a maximum, and a table without the rule does not report a long line`() {
        val script = "#!/bin/sh\n# one two three four five six seven eight nine\nx=1\n"
        val named = result(LANGUAGES + "rules = [\"$RULE\"]\n", "a.sh" to script)
        val other = "rules = [\"comment-is-a-reference\"]\n"

        assertThat(named.exitCode).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(named.failures.single()).contains(RULE, "max-line-length")
        assertThat(result(LANGUAGES + other, "a.sh" to script).failures).isEmpty()
        assertThat(long(LANGUAGES + other + MAX, "a.sh" to script)).isEmpty()
    }

    private companion object {
        const val RULE = "short-comment-lines"
        const val KIND = "long-comment-line"

        const val SURROGATE_PAIR_LETTER = "\uD835\uDD38"
        const val LANGUAGES = "[comments]\nlanguages = [\"shell\", \"typescript\"]\n"
        const val MAX = "max-line-length = 40\n"
        const val LIMITED = "$LANGUAGES${MAX}rules = [\"$RULE\"]\n"
    }
}

package de.seuhd.codeslop.cli.checks.comments

import de.seuhd.codeslop.cli.check.ExemptionComment
import de.seuhd.codeslop.cli.checks.comments.CommentGroup.Kind
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/**
 * The doc comments and the other comments of the formats of configuration files, by the comment profile of each
 * format: TOML, YAML, XML, Dockerfile, shellcheckrc, and newsyslog.conf.
 */
class ConfigFileCommentsTest {
    private val exemptionComment = ExemptionComment(emptyList(), emptySet())

    private fun groups(
        path: String,
        text: String
    ): List<CommentGroup> {
        val language = checkNotNull(Languages.of(path) { text })
        return CommentExtractor(CommentSyntax.of(language.id, emptyList()), exemptionComment).groups(
            SourceFile(path, language, text)
        )
    }

    private fun kinds(
        path: String,
        text: String
    ): List<Pair<Int, Kind>> = groups(path, text).map { it.line to it.kind }

    @Test
    fun `in TOML, the header and a comment above a table or a key are doc comments, and any other is none`() {
        val toml =
            "# The tasks.\n\n# The tools.\n[tools]\n# Java for the hooks.\njava = \"25\" # exact\n" +
                "\"http:x\" = { version = \"1\" }\nrun = [\n    # The image first.\n    \"docker build\",\n]\n" +
                "# Kept for later.\n\n# A dotted key.\na . 'b' = 1\n"

        assertThat(kinds("mise.toml", toml)).containsExactly(
            1 to Kind.DOC,
            3 to Kind.DOC,
            5 to Kind.DOC,
            6 to Kind.LINE,
            9 to Kind.LINE,
            12 to Kind.LINE,
            14 to Kind.DOC
        )
    }

    @Test
    fun `in YAML, the header and a comment above a key, also of a sequence entry, are doc comments`() {
        val yaml =
            "# The limits.\nlineLength: 120\nfiles:\n  # The memory file.\n  - path: CLAUDE.md\n" +
                "    maxLines: 200 # the target\ncommand:\n  # Without fsync.\n  - postgres\n" +
                "steps:\n  - uses: actions/checkout@3d3c42e # v7.0.1\n# Kept.\n\n\"quoted key\": 1\n"

        val groups = groups("config/markdown/limits.yml", yaml)

        assertThat(groups.map { it.line to it.kind }).containsExactly(
            1 to Kind.DOC,
            4 to Kind.DOC,
            6 to Kind.LINE,
            8 to Kind.LINE,
            11 to Kind.LINE,
            12 to Kind.LINE
        )
        assertThat(groups.map { it.directive }).containsExactly(false, false, false, false, true, false)
    }

    @Test
    fun `in XML, the header after the prolog and a comment above an element are doc comments`() {
        val plist =
            "<?xml version=\"1.0\"?>\n<!DOCTYPE plist PUBLIC \"-//Apple//DTD PLIST 1.0//EN\" \"x.dtd\">\n" +
                "<!-- Rendered by mac/install.sh: starts\n     mac/agent.sh. -->\n\n<plist version=\"1.0\">\n<dict>\n" +
                "    <!-- The name of the job. -->\n    <key>Label</key>\n    <string>a</string> <!-- the agent -->\n" +
                "    <!-- Kept. -->\n\n</dict>\n</plist>\n"

        val groups = groups("mac/de.se-uhd.mac-agent.plist", plist)

        assertThat(groups.map { it.line to it.kind }).containsExactly(
            3 to Kind.DOC,
            8 to Kind.DOC,
            10 to Kind.BLOCK,
            11 to Kind.BLOCK
        )
        assertThat(groups.first().lines).containsExactly("Rendered by mac/install.sh: starts", "mac/agent.sh.")
    }

    @Test
    fun `in a Dockerfile, the header after the directives and a comment above FROM are doc comments`() {
        val dockerfile =
            "# syntax=docker/dockerfile:1\n\n# Image for the tests.\nFROM ubuntu:26.04 AS build\n" +
                "# Install the tools.\nRUN apt-get update\n# The stage of the runtime.\nfrom eclipse-temurin:25\n"

        val groups = groups("tests/Dockerfile", dockerfile)

        assertThat(groups.map { it.line to it.kind }).containsExactly(
            1 to Kind.DOC,
            3 to Kind.DOC,
            5 to Kind.LINE,
            7 to Kind.DOC
        )
        assertThat(groups.first().directive).isTrue()
    }

    @Test
    fun `in a shellcheckrc file and in newsyslog conf, only the header is a doc comment`() {
        val rc = "# Follow the sources.\nexternal-sources=true\n# Relative to the script.\nsource-path=SCRIPTDIR # x\n"
        val conf = "# Installed by mac/install.sh.\n# logfilename  mode\n/var/log/a.log 640 3 1000 * J # why\n"

        assertThat(kinds(".shellcheckrc", rc)).containsExactly(1 to Kind.DOC, 3 to Kind.LINE, 4 to Kind.LINE)
        assertThat(kinds("mac/newsyslog.conf", conf)).containsExactly(1 to Kind.DOC, 3 to Kind.LINE)
    }
}

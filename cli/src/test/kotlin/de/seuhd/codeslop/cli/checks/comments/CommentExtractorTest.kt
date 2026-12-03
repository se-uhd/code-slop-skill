package de.seuhd.codeslop.cli.checks.comments

import de.seuhd.codeslop.cli.catalog.Profile
import de.seuhd.codeslop.cli.check.ExemptionComment
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class CommentExtractorTest {
    private val typescript = checkNotNull(Languages.byId("typescript"))
    private val docMarker = CommentSyntax(listOf("/**"), null, null, false, null, emptySet(), false, null, emptyList())
    private val exemptionComment = ExemptionComment(emptyList(), emptySet())
    private val shell = CommentExtractor(CommentSyntax.of("shell", emptyList()), exemptionComment)

    private fun groups(
        language: String,
        path: String,
        text: String
    ): List<CommentGroup> =
        CommentExtractor(CommentSyntax.of(language, emptyList()), exemptionComment).groups(
            SourceFile(path, checkNotNull(Languages.byId(language)), text)
        )

    private fun shellKinds(text: String): List<Pair<Int, CommentGroup.Kind>> =
        shell
            .groups(
                SourceFile("lib/common.sh", checkNotNull(Languages.byId("shell")), text)
            ).map { it.line to it.kind }

    @Test
    fun `without the conventions of a profile, a comment with a doc marker is a block comment`() {
        val file = SourceFile("a.ts", typescript, "/** One. */\nconst a = 1;\n")

        assertThat(CommentExtractor(CommentSyntax.NONE, exemptionComment).groups(file).map { it.kind })
            .containsExactly(CommentGroup.Kind.BLOCK)
        assertThat(
            CommentExtractor(docMarker, exemptionComment).groups(file).map { it.kind }
        ).containsExactly(CommentGroup.Kind.DOC)
    }

    @Test
    fun `a comment before code on its line is no trailing comment, and a comment after code is one`() {
        val file = SourceFile("a.ts", typescript, "const a = 1;\n/* x */ const b = 2;\nconst c = 3; // y\n")

        val groups = CommentExtractor(docMarker, exemptionComment).groups(file)

        assertThat(groups.map { it.line to it.trailing }).containsExactly(2 to false, 3 to true)
    }

    @Test
    fun `the lines of an exemption comment are no comment text, unless the exemption comment follows other text`() {
        val known = setOf("always-passing-test")
        val bare = ExemptionComment(emptyList(), known)
        val pointer = ExemptionComment(listOf(Regex("ADR-\\d{3} ")), known)
        val file =
            SourceFile(
                "a.ts",
                typescript,
                "// code-slop: allow always-passing-test the fake\n// answers late\n//\n// The rest.\nconst a = 1;\n" +
                    "// ADR-001 code-slop: allow always-passing-test the fake\n// answers late\nconst b = 2;\n"
            )

        val plain = CommentExtractor(docMarker, bare).groups(file)
        val prefixed = CommentExtractor(docMarker, pointer).groups(file)

        assertThat(plain.map { it.text.size }).containsExactly(2, 2)
        assertThat(prefixed.map { it.text.size }).containsExactly(4, 2)
    }

    @Test
    fun `in a shell script, a comment above an assignment at the start of a line is a doc comment`() {
        val script =
            "# shellcheck shell=bash\n# Shared helpers for the commands in bin/.\n\n" +
                $$"LOCK_DIR=${LOCK_DIR:-/run/seuhd-infra}\n" +
                "# How long a job waits for the lock of another job. The run of mattermost-plugin-update-own\n" +
                $$"# ends within its TimeoutStartSec of 10 minutes.\nLOCK_WAIT_SECONDS=${LOCK_WAIT_SECONDS:-900}\n" +
                "# Root-owned and outside the repository.\nALLOWED_SIGNERS=/etc/seuhd-infra/allowed_signers\n" +
                "# The hosts.\nHOSTS[0]=a\n# More hosts.\nHOSTS+=(b)\n# The mode.\ndeclare -r MODE=dry\n" +
                "# The id.\ntypeset ID=1\n# The key.\nreadonly KEY\n# The path.\nexport PATH=/bin\n" +
                "# Not an assignment.\nLOCK_DIR == x\n"

        assertThat(shellKinds(script)).containsExactly(
            1 to CommentGroup.Kind.DOC,
            5 to CommentGroup.Kind.DOC,
            8 to CommentGroup.Kind.DOC,
            10 to CommentGroup.Kind.DOC,
            12 to CommentGroup.Kind.DOC,
            14 to CommentGroup.Kind.DOC,
            16 to CommentGroup.Kind.DOC,
            18 to CommentGroup.Kind.DOC,
            20 to CommentGroup.Kind.DOC,
            22 to CommentGroup.Kind.LINE
        )
    }

    @Test
    fun `in a shell script, a comment above an assignment in the body of a function stays a comment`() {
        val script =
            "run() {\n    # The count.\n    count=1\n# The total.\ntotal=2\n}\n" +
                "function work {\n# The mode.\nreadonly MODE=a\n    # Helper.\n    inner() { :; }\n}\n" +
                "function other() {\n# The rest.\nREST=1\n}\n# After the functions.\nAFTER=1\n"

        assertThat(shellKinds(script)).containsExactly(
            2 to CommentGroup.Kind.LINE,
            4 to CommentGroup.Kind.LINE,
            8 to CommentGroup.Kind.LINE,
            10 to CommentGroup.Kind.LINE,
            14 to CommentGroup.Kind.LINE,
            17 to CommentGroup.Kind.DOC
        )
    }

    @Test
    fun `the examples of short-doc-comment of the shell profile are doc comments above a variable`() {
        val rule =
            Profile.bundled.single { it.id == "shell/comments" }.config.tables("rule").single {
                it.string("id") == "short-doc-comment"
            }

        listOf("bad", "good").forEach { key ->
            val groups =
                shell.groups(SourceFile("lib/common.sh", checkNotNull(Languages.byId("shell")), rule.string(key)!!))

            assertThat(groups.map { it.kind }).describedAs(key).containsExactly(CommentGroup.Kind.DOC)
        }
    }

    @Test
    fun `in jq, the header and a comment above a definition are doc comments, and a comment in a body is none`() {
        val module =
            "# The reports.\n\n# The schema.\ndef SCHEMA: 2;\n# kept(f): the entries.\ndef kept(f):\n" +
                "    # The first.\n    def first: .[0];\n    # Each.\n    [.[] | f];\n# After.\n.a\n"

        assertThat(groups("jq", "lib/mac-report.jq", module).map { it.line to it.kind }).containsExactly(
            1 to CommentGroup.Kind.DOC,
            3 to CommentGroup.Kind.DOC,
            5 to CommentGroup.Kind.DOC,
            7 to CommentGroup.Kind.LINE,
            9 to CommentGroup.Kind.LINE,
            11 to CommentGroup.Kind.LINE
        )
    }

    @Test
    fun `a comment of jq that goes on after a backslash has a line of text for each of its lines`() {
        val module = "# The sum of the arguments. \\\nexec jq --args -n\n# usage: total [numbers...]\ndef total: add;\n"

        val group = groups("jq", "bin/total.jq", module).single()

        assertThat(listOf(group.line, group.endLine)).containsExactly(1, 3)
        assertThat(
            group.lines
        ).containsExactly("The sum of the arguments. ", "exec jq --args -n", "usage: total [numbers...]")
        assertThat(group.kind).isEqualTo(CommentGroup.Kind.DOC)
    }

    @Test
    fun `in a unit of systemd, the comments before the first section are the doc comment, and any other is none`() {
        val unit =
            "# Reports the commands.\n; Started every minute.\n[Unit]\nDescription=Poll\n\n[Service]\n" +
                "# The socket.\nRuntimeDirectory=mattermost\n"

        val groups = groups("systemd", "systemd/mac-update-poll.service", unit)

        assertThat(groups.map { it.line to it.kind }).containsExactly(
            1 to CommentGroup.Kind.DOC,
            7 to CommentGroup.Kind.LINE
        )
        assertThat(groups.first().lines).containsExactly("Reports the commands.", "Started every minute.")
    }
}

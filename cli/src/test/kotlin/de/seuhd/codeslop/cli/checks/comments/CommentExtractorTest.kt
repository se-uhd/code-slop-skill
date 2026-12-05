package de.seuhd.codeslop.cli.checks.comments

import de.seuhd.codeslop.cli.catalog.Profile
import de.seuhd.codeslop.cli.check.ExemptionComment
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource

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
    fun `two doc comments on consecutive lines form one group that keeps the line of each text line`() {
        val file = SourceFile("a.ts", typescript, "/** One. */\n/**\n * Two.\n *\n * Three.\n */\nconst a = 1;\n")

        val group = CommentExtractor(docMarker, exemptionComment).groups(file).single()

        assertThat(group.lines.zip(group.textLines)).containsExactly("One." to 1, "Two." to 3, "" to 4, "Three." to 5)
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

    @ParameterizedTest(name = "{0}")
    @MethodSource("nested")
    fun `a line comment above a definition in a body is no doc comment, as in the body of a function of Go`(
        language: String,
        path: String,
        text: String,
        kinds: List<Pair<Int, CommentGroup.Kind>>
    ) {
        assertThat(groups(language, path, text).map { it.line to it.kind }).isEqualTo(kinds)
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

    @Test
    fun `reads the comments of a program in a shell script with the conventions of its language`() {
        val script =
            "#!/usr/bin/env bash\n# ADR-001 the agent\nlisten() {\n    awk '/^p/ { pid = 1 }\n" +
                $$"        # Skip the loopback addresses.\n        { print pid }' \"$1\"\n" +
                "    jq -n '# Not the header of a module.\n        .[0]'\n" +
                $$"    perl -e 'my $n = $#ARGV; # no comment\n        # A comment of perl.\n        print $n'\n}\n"

        val groups = groups("shell", "mac/agent.sh", script)

        assertThat(groups.map { it.line to it.kind }).containsExactly(1 to DOC, 5 to LINE, 7 to LINE, 10 to LINE)
        assertThat(groups.map { it.lines.last() }).containsExactly(
            "ADR-001 the agent",
            "Skip the loopback addresses.",
            "Not the header of a module.",
            "A comment of perl."
        )
        assertThat(groups.filter { it.license }).isEmpty()
    }

    @Test
    fun `a comment of a program above a definition of its language is a doc comment of the program`() {
        val script =
            "f() {\n    jq -n '\n        # entry: one entry.\n        def entry: {name};\n" +
                "        [entry]'\n}\n"

        val groups = groups("shell", "lib/report.sh", script)

        assertThat(groups.map { it.line to it.kind }).containsExactly(3 to DOC)
    }

    @Test
    fun `an exemption comment of a program exempts the code of the program below it, and no line after it`() {
        val rule = "no-avoided-words-in-comments"
        val exemption = ExemptionComment(emptyList(), setOf(rule))
        val script =
            "awk '\n    # code-slop: allow $rule the name of a field\n    { print \"quietly\" }' f\n" +
                "# quietly\n"
        val file = SourceFile("a.sh", checkNotNull(Languages.byId("shell")), script)
        val groups = CommentExtractor(CommentSyntax.of("shell", emptyList()), exemption).groups(file)

        val exempt = CommentExemptions(file, groups, exemption)

        assertThat(exempt.covers(rule, 3)).isTrue()
        assertThat(exempt.covers(rule, 4)).isFalse()
    }

    companion object {
        private val DOC = CommentGroup.Kind.DOC
        private val LINE = CommentGroup.Kind.LINE

        @JvmStatic
        fun nested(): List<Arguments> =
            listOf(
                Arguments.of(
                    "go",
                    "run.go",
                    "package p\n\n// Run runs.\nfunc Run() {\n\t// A first list.\n\tlist := func() {}\n\tlist()\n}\n",
                    listOf(3 to DOC, 5 to LINE)
                ),
                Arguments.of(
                    "jq",
                    "a.jq",
                    "# run: runs.\ndef run:\n    # A first list.\n    def list: 1;\n    list;\n",
                    listOf(1 to DOC, 3 to LINE)
                ),
                Arguments.of(
                    "python",
                    "run.py",
                    "def run():\n    # A first list.\n    def listed():\n        pass\n",
                    listOf(2 to LINE)
                ),
                Arguments.of(
                    "kotlin",
                    "Run.kt",
                    "// Runs.\nfun run() {\n    // A first list.\n    fun list() {}\n}\n",
                    listOf(1 to LINE, 3 to LINE)
                ),
                Arguments.of(
                    "typescript",
                    "run.ts",
                    "// Runs.\nfunction run() {\n  // A first list.\n  function list() {}\n}\n",
                    listOf(1 to LINE, 3 to LINE)
                ),
                Arguments.of(
                    "shell",
                    "tests/mac-agent.bats",
                    "# run: runs.\nrun() {\n    # A first list.\n    run_as() { return 142; }\n}\n" +
                        "@test \"the agent waits\" {\n    # A first list that does not end in time.\n" +
                        "    run_as() { return 142; }\n}\nwork()\n{\n    # A label.\n    list() { :; }\n}\n" +
                        "sub() (\n    # A label.\n    list() { :; }\n)\n",
                    listOf(1 to DOC, 3 to LINE, 7 to LINE, 12 to LINE, 16 to LINE)
                )
            )
    }
}

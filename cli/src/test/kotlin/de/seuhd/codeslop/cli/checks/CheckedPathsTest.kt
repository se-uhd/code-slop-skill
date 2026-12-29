package de.seuhd.codeslop.cli.checks

import de.seuhd.codeslop.cli.Cli
import de.seuhd.codeslop.cli.Terminal
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.support.OutputRows
import de.seuhd.codeslop.cli.support.Repository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions

/** The paths that `check-comments` and `check-markdown` read or leave out, through the command line. */
class CheckedPathsTest {
    @TempDir
    lateinit var work: Path

    private val repository by lazy {
        Repository(work.resolve("repo")).also {
            it.write("code-slop.toml", "$COMMENTS\nexclude = [\"old/**\"]\n[markdown]\nexclude = [\"CHANGELOG.md\"]\n")
            it.write("CHANGELOG.md", "# Notes\n")
            it.write("old/a.py", COMMENT)
            it.write("old/b.py", COMMENT)
            it.write("src/c.py", COMMENT)
        }
    }

    private data class Output(
        val code: Int,
        val findings: List<Pair<String?, String>>,
        val notes: List<Pair<String?, String>>
    )

    private fun run(
        root: Path,
        vararg args: String
    ): Output {
        val out = ByteArrayOutputStream()
        val err = ByteArrayOutputStream()
        val terminal = Terminal(PrintStream(out), PrintStream(err), root, ByteArrayInputStream(ByteArray(0)))
        val code = Cli(terminal).run(args.toList() + listOf("--root", root.toString()))
        return Output(code, OutputRows.placesAndKinds(err.toString()), OutputRows.placesAndKinds(out.toString()))
    }

    @Test
    fun `a given file or folder that exclude leaves out gives a note and does not fail the check`() {
        val absolute = repository.root.resolve("old/b.py").toString()

        val comments = run(repository.root, "check-comments", "old/a.py", "old", absolute)
        val markdown = run(repository.root, "check-markdown", "CHANGELOG.md")

        val notes = listOf("old/a.py", "old", absolute).map { it to EXCLUDED }
        assertThat(comments).isEqualTo(Output(CheckResult.EXIT_CLEAN, emptyList(), notes))
        assertThat(markdown).isEqualTo(Output(CheckResult.EXIT_CLEAN, emptyList(), listOf("CHANGELOG.md" to EXCLUDED)))
    }

    @Test
    fun `a path that the check reads at least in part and a call without paths give no note about exclude`() {
        val finding = listOf("src/c.py:1" to "comment-that-is-not-a-reference")

        val outputs = listOf(arrayOf("src/c.py"), arrayOf("."), emptyArray()).map { run(repository.root, COMMAND, *it) }

        assertThat(outputs).containsOnly(Output(CheckResult.EXIT_ISSUES, finding, emptyList()))
    }

    @Test
    fun `a given path keeps the row of an exclude of the wrong type`() {
        repository.write("code-slop.toml", "[markdown]\nexclude = \"CHANGELOG.md\"\n")

        val output = run(repository.root, "check-markdown", "CHANGELOG.md")

        assertThat(output)
            .isEqualTo(Output(CheckResult.EXIT_FAILURE, listOf(null to "invalid-setting"), emptyList()))
    }

    @Test
    fun `check-files gives no note about an edited file that exclude leaves out`() {
        repository.commit()
        repository.write("old/a.py", COMMENT + COMMENT)

        val output = run(repository.root, "check-files", "old/a.py")

        assertThat(output).isEqualTo(Output(CheckResult.EXIT_CLEAN, emptyList(), emptyList()))
    }

    @Test
    fun `check-markdown names each folder of records that it does not read without a template`() {
        for (path in listOf("docs/adr/001-a.md", "docs/adr/001-b.md", "doc/decisions/0001-c.md", "docs/adr/notes.md")) {
            repository.write(path, "Text\n")
        }

        val all = run(repository.root, "check-markdown")
        val record = run(repository.root, "check-markdown", "docs/adr/001-a.md")
        val other = run(repository.root, "check-markdown", "docs/adr/notes.md")

        val folders = listOf("docs/adr", "doc/decisions").map { it to MISSING_TEMPLATE }
        assertThat(all).isEqualTo(Output(CheckResult.EXIT_CLEAN, emptyList(), folders))
        assertThat(record).isEqualTo(Output(CheckResult.EXIT_CLEAN, emptyList(), folders.take(1)))
        assertThat(other).isEqualTo(Output(CheckResult.EXIT_CLEAN, emptyList(), emptyList()))
    }

    @Test
    fun `check-markdown gives no note about records that exclude leaves out, with a template, or with the rule off`() {
        val adr = "[rules.architecture-decision-record]\n"
        repository.write("docs/adr/001-a.md", "# A\n")
        repository.write("form.md", "# Title\n")
        val configurations =
            listOf(
                "[markdown]\nexclude = [\"CHANGELOG.md\", \"docs/adr/**\"]\n",
                "[markdown]\nexclude = [\"CHANGELOG.md\"]\n${adr}template = \"form.md\"\n",
                "[markdown]\nexclude = [\"CHANGELOG.md\"]\n${adr}enabled = false\nreason = \"no fixed form\"\n"
            )

        val outputs =
            configurations.map {
                repository.write("code-slop.toml", it)
                run(repository.root, "check-markdown")
            }

        assertThat(outputs).containsOnly(Output(CheckResult.EXIT_CLEAN, emptyList(), emptyList()))
    }

    @Test
    fun `check-files gives no note about an edited record without a template`() {
        repository.commit()
        repository.write("docs/adr/001-a.md", "Text\n")

        val output = run(repository.root, "check-files", "docs/adr/001-a.md")

        assertThat(output).isEqualTo(Output(CheckResult.EXIT_CLEAN, emptyList(), emptyList()))
    }

    @Test
    fun `check-comments without paths outside a Git repository reads the files on disk except the build output`() {
        val root = Files.createDirectories(work.resolve("plain")).toRealPath()
        val texts =
            mapOf("code-slop.toml" to "$COMMENTS\n") +
                listOf("a.py", "src/b.py", "cli/build/c.py", "web/node_modules/d/e.py").associateWith { COMMENT }
        for ([path, text] in texts) {
            Files.createDirectories(root.resolve(path).parent)
            Files.writeString(root.resolve(path), text)
        }

        val output = run(root, COMMAND)

        val findings = listOf("a.py:1", "src/b.py:1").map { it to "comment-that-is-not-a-reference" }
        assertThat(output).isEqualTo(Output(CheckResult.EXIT_ISSUES, findings, emptyList()))
    }

    @ParameterizedTest
    @CsvSource("check-comments, .py", "check-markdown, .md", "scan-tests, .kt")
    fun `a check of all files outside a Git repository passes by a folder that it leaves out, and fails for another`(
        command: String,
        extension: String
    ) {
        val root = Files.createDirectories(work.resolve("plain")).toRealPath()
        val closed = PosixFilePermissions.fromString("---------")
        Files.writeString(root.resolve("code-slop.toml"), "$COMMENTS\n$CHANGELOG_OFF")
        for (folder in listOf("sub/.git/hooks", "sub/.gradle").map(root::resolve)) {
            Files.createDirectories(folder)
            Files.writeString(folder.resolve("a$extension"), COMMENT)
            Files.writeString(folder.resolve("ATest.kt"), SLEEPY)
        }
        val build = Files.createDirectories(root.resolve("build"))
        Files.setPosixFilePermissions(build, closed)

        val leftOut = run(root, command)
        val source = Files.createDirectories(root.resolve("src/x"))
        Files.setPosixFilePermissions(source, closed)
        val unread = listOf(run(root, command), run(root, command, "src"))
        listOf(build, source).forEach {
            Files.setPosixFilePermissions(it, PosixFilePermissions.fromString("rwx------"))
        }

        assertThat(leftOut.code).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(unread).allSatisfy {
            assertThat(it.code).isEqualTo(CheckResult.EXIT_FAILURE)
            assertThat(it.findings).containsExactly("code-slop $command" to "unreadable-file")
        }
    }

    private companion object {
        const val COMMAND = "check-comments"
        const val CHANGELOG_OFF = "[rules.keep-a-changelog]\nenabled = false\nreason = \"no release\"\n"
        const val COMMENTS = "[comments]\nlanguages = [\"python\"]"
        const val COMMENT = "# Loads the file.\nx = 1\n"
        const val SLEEPY =
            "import org.junit.jupiter.api.Test\n\nclass A {\n    @Test\n    fun a() = Thread.sleep(10)\n}\n"
        const val EXCLUDED = "excluded-path"
        const val MISSING_TEMPLATE = "missing-adr-template"
    }
}

package de.seuhd.codeslop.cli.hook

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.nio.file.Files
import java.nio.file.Path

class CommandsTest {
    @TempDir
    lateinit var work: Path

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            "git commit -m x|.",
            "cd sub && git -c core.hooksPath=.githooks commit -q -F - <<'EOF'|sub",
            "git -C sub commit --amend|sub",
            "cd sub; cd deeper && git -C 'with space' commit|sub/deeper/with space",
            "git add x && git commit|."
        ]
    )
    fun `finds the directory of a commit`(
        command: String,
        directory: String
    ) {
        Files.createDirectories(work.resolve("sub/deeper/with space"))

        assertThat(Commands.commitDirectories(command, work)).containsExactly(work.resolve(directory).normalize())
    }

    @ParameterizedTest
    @CsvSource(value = ["git commit-tree HEAD^{tree}", "git log --grep commit", "echo gitcommit", "ls"])
    fun `ignores commands without a commit`(command: String) {
        assertThat(Commands.commitDirectories(command, work)).isEmpty()
    }

    @Test
    fun `falls back to the working directory when the directory of the commit is missing`() {
        assertThat(Commands.commitDirectories("cd missing && git commit", work)).containsExactly(work)
    }

    @Test
    fun `reads the file of an edit of Claude Code and of pi`() {
        val claude = event(tool = "edit", file = "docs/a.md")
        val pi = event(tool = "write", file = "@/abs/b.md")

        assertThat(Commands.editedFiles(claude)).containsExactly(work.resolve("docs/a.md"))
        assertThat(Commands.editedFiles(pi)).containsExactly(Path.of("/abs/b.md"))
    }

    @Test
    fun `reads the files of a patch of Codex without the deleted and moved ones`() {
        val patch =
            "*** Begin Patch\n*** Update File: README.md\n@@\n*** Add File: x/CLAUDE.md\n+text\n" +
                "*** Update File: old.md\n*** Move to: new.md\n*** Delete File: gone.md\n*** End Patch"

        val files = Commands.editedFiles(event(tool = "apply_patch", command = patch))

        assertThat(
            files
        ).containsExactly(work.resolve("README.md"), work.resolve("x/CLAUDE.md"), work.resolve("new.md"))
    }

    @Test
    fun `reads the files that a patch of Codex deletes or moves away`() {
        val patch =
            "*** Begin Patch\n*** Update File: README.md\n@@\n*** Update File: old.tsv\n*** Move to: new.tsv\n" +
                "*** Delete File: gone.tsv\n*** End Patch"

        val files = Commands.removedFiles(event(tool = "apply_patch", command = patch))

        assertThat(files).containsExactly(work.resolve("old.tsv"), work.resolve("gone.tsv"))
    }

    @Test
    fun `reads a header of a patch of Codex after Unicode whitespace at either end of its line, as Codex does`() {
        val patch =
            "*** Begin Patch\n *** Add File: a.md\n+x\n\t*** Update File: b.md\n@@\n *** Delete File: c.md\n" +
                "*** Add File: d.md \n+x\n  *** Update File: e.md\n  *** Move to: f.md\n*** End Patch"
        val event = event(tool = "apply_patch", command = patch)

        val edited = Commands.editedFiles(event)
        val removed = Commands.removedFiles(event)

        assertThat(edited).containsExactly(*listOf("a.md", "b.md", "d.md", "f.md").map(work::resolve).toTypedArray())
        assertThat(removed).containsExactly(work.resolve("c.md"), work.resolve("e.md"))
    }

    @Test
    fun `does not read a file from a tool that edits nothing`() {
        assertThat(Commands.editedFiles(event(tool = "read", file = "a.md"))).isEmpty()
    }

    @Test
    fun `reads the file of a multiple edit and no file of an edit without path`() {
        assertThat(Commands.editedFiles(event(tool = "multiedit", file = "a.md"))).containsExactly(work.resolve("a.md"))
        assertThat(Commands.editedFiles(event(tool = "edit"))).isEmpty()
    }

    @Test
    fun `takes a lone quote for a directory name and not for a quoted one`() {
        assertThat(Commands.commitDirectories("git -C ' commit", work)).containsExactly(work)
    }

    @Test
    fun `expands the home directory of the environment in the directory of a commit`() {
        val home = Path.of(Posts.home())

        assertThat(Commands.commitDirectories("cd ~ && git commit", work)).containsExactly(home.normalize())
        assertThat(Commands.commitDirectories("git -C ~/. commit", work)).containsExactly(home.normalize())
    }

    private fun event(
        tool: String,
        file: String? = null,
        command: String? = null
    ) = HookEvent("PostToolUse", tool, command, file, work, stopHookActive = false, sessionId = null)
}

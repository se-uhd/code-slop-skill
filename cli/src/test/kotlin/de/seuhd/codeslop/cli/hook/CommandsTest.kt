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
    fun `reads no file from a tool that edits nothing`() {
        assertThat(Commands.editedFiles(event(tool = "read", file = "a.md"))).isEmpty()
    }

    private fun event(
        tool: String,
        file: String? = null,
        command: String? = null
    ) = HookEvent("PostToolUse", tool, command, file, work, stopHookActive = false, sessionId = null)
}

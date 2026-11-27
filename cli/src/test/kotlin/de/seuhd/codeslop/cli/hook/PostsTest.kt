package de.seuhd.codeslop.cli.hook

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Files
import java.nio.file.Path

/** The texts that a shell command or an MCP tool posts, read from the command without running it. */
class PostsTest {
    @TempDir
    lateinit var work: Path

    private fun posts(command: String): List<Text> = Posts.ofCommand(command, work)

    private fun bodies(command: String): List<String> = posts(command).map { it.body }

    @Test
    fun `reads the title and the body of gh pr create`() {
        val posts = posts("gh pr create --title 'Add the parser' --body \"Adds the parser.\"")

        assertThat(posts).containsExactly(
            Text("gh pr create --title", "Add the parser", markdown = false),
            Text("gh pr create --body", "Adds the parser.")
        )
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "gh pr comment 12 -b 'Fixed \u2014 see the log'",
            "gh pr comment 12 --body='Fixed \u2014 see the log'",
            "gh pr comment 12 -b='Fixed \u2014 see the log'",
            "gh issue comment 3 '-bFixed \u2014 see the log'",
            "gh pr review 12 --comment -b 'Fixed \u2014 see the log'",
            "gh issue edit 3 --body 'Fixed \u2014 see the log'",
            "cd docs && gh pr edit 12 --body 'Fixed \u2014 see the log'"
        ]
    )
    fun `reads a body in every spelling of the option`(command: String) {
        assertThat(bodies(command)).containsExactly("Fixed \u2014 see the log")
    }

    @Test
    fun `reads the body of the Claude Code pattern with a heredoc in a command substitution`() {
        val command =
            "gh pr create --title \"Add it\" --body \"\$(cat <<'EOF'\n## Summary\n" +
                "- Adds the parser (and its tests).\nEOF\n)\""

        assertThat(bodies(command)).containsExactly("Add it", "## Summary\n- Adds the parser (and its tests).")
    }

    @Test
    fun `reads an escaped space, a backtick substitution, and a title as no Markdown`() {
        val posts = posts("gh pr create --title `echo Add it` --body Adds\\ the\\ parser")

        assertThat(posts.map { it.body to it.markdown }).containsExactly("Add it" to false, "Adds the parser" to true)
    }

    @Test
    fun `splits a line into commands with their words and operators`() {
        val commands = ShellLine("a 'b c' | d && e; f", ::error).commands()

        assertThat(commands.map { it.words to it.operator }).containsExactly(
            listOf("a", "b c") to "|",
            listOf("d") to "&&",
            listOf("e") to ";",
            listOf("f") to null
        )
    }

    @Test
    fun `reads a body from a heredoc or a pipe on the standard input`() {
        val heredoc = "gh pr create -t T --body-file - <<'EOF'\nThe body.\nEOF\n"
        val pipe = "printf '%s' 'The body.' | gh issue create -t T -F -"
        val herestring = "gh issue comment 3 --body-file /dev/stdin <<< 'The body.'"

        assertThat(bodies(heredoc)).containsExactly("T", "The body.\n")
        assertThat(bodies(pipe)).containsExactly("T", "The body.")
        assertThat(bodies(herestring)).containsExactly("The body.\n")
    }

    @Test
    fun `reads the body file relative to the directory of the command, and never runs a substitution`() {
        Files.createDirectories(work.resolve("docs"))
        Files.writeString(work.resolve("docs/body.md"), "From the file.\n")
        val marker = work.resolve("ran")

        val texts = bodies("cd docs; gh pr create -F body.md --title \"\$(touch $marker)\"")

        assertThat(texts).containsExactly("From the file.\n", ShellLine.UNKNOWN)
        assertThat(marker).doesNotExist()
    }

    @Test
    fun `reads a file of a cat substitution and leaves out a missing body file`() {
        Files.writeString(work.resolve("notes.md"), "Notes.\n")

        assertThat(bodies("gh pr comment 1 --body \"\$(cat notes.md)\"")).containsExactly("Notes.")
        assertThat(posts("gh pr create --body-file missing.md")).isEmpty()
    }

    @Test
    fun `keeps the escapes of quotes and replaces each expansion that only a shell knows`() {
        val texts =
            bodies("gh pr comment 1 --body \"Say \\\"hi\\\" to \$USER and \${HOME} on \$(date)\" --title \$'a\\tb'")

        assertThat(texts).containsExactly("Say \"hi\" to X and X on X", "a\tb")
    }

    @Test
    fun `expands an unquoted heredoc and keeps a quoted one as written`() {
        val unquoted = "gh pr create --body-file - <<EOF\nCost: \\\$5 for \$NAME\nEOF"
        val quoted = "gh pr create --body-file - <<\"EOF\"\nCost: \$5\nEOF"

        assertThat(bodies(unquoted)).containsExactly("Cost: \$5 for X\n")
        assertThat(bodies(quoted)).containsExactly("Cost: \$5\n")
    }

    @Test
    fun `reads the options of a merge request of git push and of glab`() {
        val push =
            posts("git -C repo push -o merge_request.create -o 'merge_request.description=Adds it \u2014 now' origin x")
        val glab = posts("glab mr create -t 'Add it' -d 'Adds it.' && glab issue note 4 -m 'Done.'")

        assertThat(push.map { it.body to it.markdown }).containsExactly("Adds it \u2014 now" to true)
        assertThat(push.single().label).endsWith("description")
        assertThat(glab.map { it.label to it.body }).containsExactly(
            "glab mr create --title" to "Add it",
            "glab mr create --description" to "Adds it.",
            "glab issue note --message" to "Done."
        )
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "gh pr view 12",
            "gh pr list --search 'body'",
            "echo gh pr create --body x",
            "git push origin main",
            "git log --grep=push",
            "glab mr list",
            "# gh pr create --body x",
            "gh pr create --body"
        ]
    )
    fun `finds no post in a command that posts nothing`(command: String) {
        assertThat(posts(command)).isEmpty()
    }

    @Test
    fun `reads the command after a pipe, a subshell, and redirections`() {
        val command = "(cd . && gh pr comment 1 --body 'In a subshell') 2>&1 | tee log &> /dev/null"

        assertThat(bodies(command)).containsExactly("In a subshell")
    }

    @Test
    fun `reads the fields of an MCP tool that the configuration names`() {
        val event =
            HookEvent.parse(
                """{"hook_event_name":"PreToolUse","tool_name":"mcp__chat__post_message",
                |"tool_input":{"channel":"dev","text":"Shipped \u2014 finally","blocks":["a","b"]}}
                """.trimMargin(),
                work
            )!!
        val tools =
            listOf(PostTool(Regex("mcp__chat__.*", RegexOption.IGNORE_CASE), listOf("text", "blocks", "missing")))

        assertThat(Posts.ofTool(event, tools)).containsExactly(
            Text("mcp__chat__post_message text", "Shipped \u2014 finally"),
            Text("mcp__chat__post_message blocks", "a\nb")
        )
        assertThat(Posts.ofTool(event, listOf(PostTool(Regex("mcp__mail__.*"), listOf("text"))))).isEmpty()
    }
}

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

    private fun found(command: String): Found = Posts.ofCommand(command, work)

    private fun posts(command: String): List<Text> = found(command).texts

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
            "gh pr create --title \"Add it\" --body \"$(cat <<'EOF'\n## Summary\n" +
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

        val found = found("cd docs; gh pr create -F body.md --title \"$(touch $marker)\"")

        assertThat(found.texts.map { it.body }).containsExactly("From the file.\n")
        assertThat(found.unreadable).singleElement().asString().startsWith("gh pr create --title:")
        assertThat(marker).doesNotExist()
    }

    @Test
    fun `reads a file of a cat substitution and cannot read a missing body file`() {
        Files.writeString(work.resolve("notes.md"), "Notes.\n")

        val missing = found("gh pr create --body-file missing.md")

        assertThat(bodies("gh pr comment 1 --body \"$(cat notes.md)\"")).containsExactly("Notes.")
        assertThat(missing.texts).isEmpty()
        assertThat(missing.unreadable).singleElement().asString().startsWith("gh pr create --body-file:")
    }

    @Test
    fun `keeps the escapes of quotes and replaces each expansion that only a shell knows`() {
        val texts =
            bodies($$"gh pr create --body \"Say \\\"hi\\\" to $USER and ${HOME} on $(date)\" --title $'a\\tb'")

        assertThat(texts).containsExactly("Say \"hi\" to X and X on X", "a\tb")
    }

    @Test
    fun `expands an unquoted heredoc and keeps a quoted one as written`() {
        val unquoted = $$"gh pr create --body-file - <<EOF\nCost: \\$5 for $NAME\nEOF"
        val quoted = "gh pr create --body-file - <<\"EOF\"\nCost: $5\nEOF"

        assertThat(bodies(unquoted)).containsExactly("Cost: $5 for X\n")
        assertThat(bodies(quoted)).containsExactly("Cost: $5\n")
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
    fun `does not find a post in a command that posts nothing`(command: String) {
        assertThat(posts(command)).isEmpty()
    }

    @Test
    fun `reads a file that the line writes before it posts, and no text of a file that it appends to or rewrites`() {
        listOf("g.md", "h.md", "f.md").forEach { Files.writeString(work.resolve(it), "Old.\n") }
        val written = "printf '%s' 'One.' > a.md; printf '%s' 'Two.' &> b.md; printf x >&2; gh pr comment 1 -F a.md"
        val unknown =
            listOf(
                "printf x >> c.md; gh pr comment 1 -F c.md",
                "printf x > d.md; printf y > d.md; gh pr comment 1 -F d.md",
                "printf x | tee -a e.md; gh pr comment 1 -F e.md",
                "printf x | tee --append e.md; gh pr comment 1 -F e.md",
                "cat f.md > f.md; gh pr comment 1 -F f.md",
                "make-notes 2> h.md; gh pr comment 1 -F h.md",
                "make-notes > i.md; gh pr comment 1 -F i.md"
            )

        assertThat(
            bodies("$written; gh pr comment 2 -F b.md; gh pr comment 3 -F g.md")
        ).containsExactly("One.", "Two.", "Old.\n")
        assertThat(unknown.map { found(it).unreadable }).allMatch { it.size == 1 }
    }

    @Test
    fun `reads a group of short options as gh does, where an option before the text takes a value`() {
        assertThat(bodies("gh pr create -Ro/r -b 'Body.'")).containsExactly("Body.")
        assertThat(bodies("gh pr create -tbB -b Body")).containsExactly("bB", "Body")
        assertThat(bodies("gh pr create -Rb -t T")).containsExactly("T")
        assertThat(bodies("gh pr comment 1 --body= --repo o/r")).containsExactly("")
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

    @Test
    fun `places an absolute path and a path below the home directory without the directory of the command`() {
        val words = listOf("/tmp/x", "~", "~/notes.md", "notes.md", "~other/x", "./~/x")

        assertThat(words.filter(Posts::anchored)).containsExactly("/tmp/x", "~", "~/notes.md")
        assertThat(Posts.resolve(work, "~/notes.md", "/home/a")).isEqualTo(Path.of("/home/a/notes.md"))
        assertThat(Posts.resolve(work, "~other/x", "/home/a")).isEqualTo(work.resolve("~other/x"))
    }
}

package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.json.Json
import de.seuhd.codeslop.cli.support.Repository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Path

/**
 * The guard in the CLI before an edit tool, in a repository that requires review records (ADR 016), and before a
 * command that writes through an operand or an option value. The class also covers writes through a command
 * substitution in an expansion. `ShellGuardTest` covers the other forms.
 */
class GuardedWritesTest {
    @TempDir
    lateinit var work: Path

    private val repository by lazy {
        Repository(work.resolve("repo")).apply {
            write("code-slop.toml", "[review]\nrequired = true\n")
            commit()
            git("remote", "add", "origin", "https://example.org/repo.git")
        }
    }

    // ADR-016 the decision and the reason of the guard for an event, with a null decision when the call runs
    private fun answer(event: HookEvent): Pair<String?, String> {
        val stdout = Dispatcher(repository.root).handle(event).stdout
        val specific = (Json.parse(stdout.ifEmpty { "{}" }) as Map<*, *>)["hookSpecificOutput"] as? Map<*, *>
        return specific?.get("permissionDecision") as String? to specific?.get("permissionDecisionReason").toString()
    }

    private fun refusals(command: String): List<String> =
        CLIENTS.map { client ->
            val event = Events.parse(client, BASH, repository.root, command = command)
            answer(event).also { assertThat(it.first).isEqualTo("deny") }.second
        }

    @ParameterizedTest
    @CsvSource(
        "claude, pre-tool-use-write, .git/code-slop/reviews/r/record.json, code-slop review-record",
        "claude, pre-tool-use-notebook-edit, .git/code-slop/x.ipynb, code-slop review-record",
        "claude, pre-tool-use-notebook-edit, .git/config, pre-push",
        "pi, pre-tool-use-edit, .git/config, pre-push",
        "codex, pre-tool-use-apply-patch, .git/worktrees/wt/config.worktree, pre-push"
    )
    fun `refuses an edit tool that writes below the code-slop folder or a Git configuration file`(
        client: String,
        name: String,
        file: String,
        reason: String
    ) {
        val event = Events.parse(client, name, repository.root, file = file, text = "x")

        assertThat(answer(event)).satisfies({
            assertThat(it.first).isEqualTo("deny")
            assertThat(it.second).contains(reason)
        })
    }

    @Test
    fun `refuses a Codex patch with a guarded file in a header after whitespace, and passes one with another file`() {
        fun decide(header: String): String? {
            val text = "x\n$header\n+y"
            val event = Events.parse("codex", "pre-tool-use-apply-patch", repository.root, file = "a.txt", text = text)
            return answer(event).first
        }
        val guarded =
            listOf(
                " $MARKER Add File: .git/config",
                "\t$MARKER Update File: .git/code-slop/guard",
                " $MARKER Delete File: .git/config.worktree"
            )

        assertThat(guarded.map(::decide)).containsOnly("deny")
        assertThat(decide(" $MARKER Add File: b.txt")).isNull()
    }

    @Test
    fun `passes an edit tool that writes elsewhere, also a file named as a Git configuration file`() {
        val files = listOf("src/app.kt", "fixtures/.gitconfig", "dotfiles/.config/git/config", "docs/packed-refs.md")

        val answers =
            files.map { file ->
                val event = Events.parse("claude", "pre-tool-use-write", repository.root, file = file, text = "x")
                answer(event)
            }

        assertThat(answers.map { it.first }).containsOnly(null)
    }

    @Test
    fun `expands a tilde with HOME of the environment`() {
        val root = repository.root
        val guard = ShellGuard(Worktrees(root), root, { Config.committed(it) }, mapOf("HOME" to "${root.parent}"))
        val decide = { command: String ->
            guard.decide(Events.parse("claude", "pre-tool-use-bash", root, command = command))
        }

        assertThat(decide("cp x ~/${root.fileName}/.git/config")).isInstanceOf(TextGuard.Decision.Deny::class.java)
        assertThat(decide("cp x ~/notes.txt")).isNull()
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            $$"cat <<EOF\n${X:-$(rm -rf .git/code-slop)}\nEOF",
            $$"echo \"${X:-$(rm -rf .git/code-slop)}\"",
            $$"echo ${X:-`touch .git/code-slop/x`}",
            "echo $(( $(rm -rf .git/code-slop) + 1 ))"
        ]
    )
    fun `refuses a write below the code-slop folder in a command substitution of an expansion`(command: String) {
        assertThat(refusals(command)).allSatisfy { assertThat(it).contains("code-slop review-record") }
    }

    private companion object {
        // ADR-016 the mark of a header of apply_patch. The tests join it with the rest of each header, so that the
        // source holds no header that the guard of an agent that edits this file reads as a write of a guarded file
        const val MARKER = "***"
        const val BASH = "pre-tool-use-bash"
        val CLIENTS = listOf("claude", "codex")
    }
}

package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.json.Json
import de.seuhd.codeslop.cli.review.Reviews
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Path

/**
 * The check of what the guard could not see (ADR 016), with the events of Claude Code and Codex. After each shell
 * command and at the end of a turn, it names a change of the hooks of a push and a push without a review record.
 */
class PushWatchTest {
    @TempDir
    lateinit var work: Path

    private val reviews by lazy {
        Reviews(work).apply {
            repository.write(".githooks/pre-push", "#!/bin/sh\nexit 0\n").toFile().setExecutable(true)
            repository.commit("chore: add the hook\n\n- Add the hook pre-push")
            repository.git("config", "core.hooksPath", ".githooks")
            remote()
            repository.git("push", "-q", "-u", "origin", "main")
        }
    }

    private fun handle(
        client: String,
        name: String,
        command: String = "ls"
    ): Map<*, *> {
        val event = Events.parse(client, name, reviews.root, command = command)
        val output = Dispatcher(reviews.root).handle(event).stdout
        return if (output.isEmpty()) emptyMap<String, Any>() else Json.parse(output) as Map<*, *>
    }

    private fun shell(client: String): Map<*, *> = handle(client, "post-tool-use-bash")

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex"])
    fun `names a change of the hooks after a shell command once, to the user and to the agent`(client: String) {
        handle(client, "user-prompt-submit")
        val quiet = shell(client)
        reviews.repository.git("config", "core.hooksPath", "/tmp/elsewhere")

        val changed = shell(client)
        val again = shell(client)

        assertThat(quiet).isEmpty()
        assertThat(changed["systemMessage"].toString()).contains("/tmp/elsewhere", "hooks")
        assertThat((changed["hookSpecificOutput"] as Map<*, *>)["additionalContext"].toString()).contains("hooks")
        assertThat(again).isEmpty()
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex"])
    fun `names a push without a review record from the reflog after a shell command and not again at the end`(
        client: String
    ) {
        handle(client, "user-prompt-submit")
        val head = reviews.commit("src/app.sh", "echo unreviewed\n")
        reviews.repository.git("push", "-q", "--no-verify", "origin", "main")

        val after = shell(client)
        val stop = handle(client, "stop")

        assertThat(after["systemMessage"].toString()).contains("refs/remotes/origin/main", head.take(12))
        assertThat(stop).isEmpty()
    }

    @Test
    fun `checks the push of a new branch from the default branch of the remote`() {
        handle("claude", "user-prompt-submit")
        reviews.repository.git("checkout", "-q", "-b", "feat")
        val head = reviews.commit("src/app.sh", "echo branch\n")
        reviews.repository.git("push", "-q", "--no-verify", "origin", "feat")

        val after = shell("codex")

        assertThat(after["systemMessage"].toString()).contains("refs/remotes/origin/feat", head.take(12))
    }

    @Test
    fun `names a push between two turns at the end of the next turn, and leaves a covered push alone`() {
        handle("claude", "user-prompt-submit")
        val base = reviews.head()
        val reviewed = reviews.commit("src/app.sh", "echo two\n")
        reviews.record(base, reviewed)
        reviews.repository.git("push", "-q", "origin", "main")
        val covered = shell("claude")
        handle("claude", "stop")
        val head = reviews.commit("src/app.sh", "echo three\n")
        reviews.repository.git("push", "-q", "--no-verify", "origin", "main")

        handle("codex", "user-prompt-submit")
        val stop = handle("codex", "stop")

        assertThat(covered).isEmpty()
        assertThat(stop["systemMessage"].toString()).contains(head.take(12))
    }

    @Test
    fun `starts the check at the first prompt after the pushes that came before it`() {
        reviews.commit("src/app.sh", "echo early\n")
        reviews.repository.git("push", "-q", "--no-verify", "origin", "main")

        handle("claude", "user-prompt-submit")
        val after = shell("claude")

        assertThat(after).isEmpty()
    }
}

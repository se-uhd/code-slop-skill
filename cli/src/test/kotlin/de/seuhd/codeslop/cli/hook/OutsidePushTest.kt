package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.json.Json
import de.seuhd.codeslop.cli.review.Reviews
import de.seuhd.codeslop.cli.support.Repository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Files
import java.nio.file.Path

/**
 * A push from a clone outside the project to a URL of a remote of the project, with the events of Claude Code and
 * Codex. The guard checks such a push against the review records of the project (ADR 016).
 */
class OutsidePushTest {
    @TempDir
    lateinit var work: Path

    private val reviews by lazy { Reviews(work) }
    private val remote by lazy { reviews.remote().also { reviews.repository.git("push", "-q", "origin", "main") } }

    private val clone by lazy {
        Repository(work.resolve("outside")).apply {
            git("remote", "add", "origin", remote.toString())
            git("fetch", "-q", "origin")
            git("reset", "-q", "--hard", "origin/main")
            git("branch", "-q", "-u", "origin/main")
        }
    }

    private fun decide(
        client: String,
        command: String
    ): Map<*, *>? {
        val event = Events.parse(client, "pre-tool-use-bash", reviews.root, command = command)
        val output = Dispatcher(reviews.root).handle(event)
        if (output.stdout.isEmpty()) return null
        return (Json.parse(output.stdout) as Map<*, *>)["hookSpecificOutput"] as Map<*, *>
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex"])
    fun `refuses a push from a clone outside the project that no review record of the project covers`(client: String) {
        clone.write("src/app.sh", "echo outside\n")
        clone.commit("feat: say outside\n\n- Say outside")
        val head = clone.git("rev-parse", "HEAD")

        val decision = decide(client, "cd ${clone.root} && git push origin main")

        assertThat(decision?.get("permissionDecision")).isEqualTo("deny")
        assertThat(decision?.get("permissionDecisionReason").toString()).contains(head.take(12))
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex"])
    fun `lets a push from a clone outside the project run when a record of the project covers its trees`(
        client: String
    ) {
        val base = reviews.head()
        check(remote.toFile().isDirectory)
        val reviewed = reviews.commit("src/app.sh", "echo two\n")
        val record = checkNotNull(reviews.record(base, reviewed).id)
        clone.write("src/app.sh", "echo two\n")
        clone.commit("feat: say two\n\n- Say two")

        val decision = decide(client, "git -C ${clone.root} push origin HEAD:main")

        assertThat(decision?.get("permissionDecision")).isNull()
        assertThat(decision?.get("additionalContext").toString()).contains(record.take(12))
    }

    @Test
    fun `asks about an outside push whose refs it cannot read, and leaves the push to another remote alone`() {
        val other = work.resolve("other.git")
        Files.createDirectories(other)
        Repository.bare(other)
        clone.git("remote", "add", "other", other.toString())
        clone.write("src/app.sh", "echo outside\n")
        clone.commit("feat: say outside\n\n- Say outside")

        val pattern = decide("claude", "git -C ${clone.root} push origin 'refs/heads/*:refs/heads/*'")
        val combined = decide("claude", "git -C ${clone.root} commit --allow-empty -m x && git -C ${clone.root} push")
        val elsewhere = decide("claude", "git -C ${clone.root} push other main")

        assertThat(listOf(pattern, combined).map { it?.get("permissionDecision") }).containsOnly("ask")
        assertThat(elsewhere).isNull()
    }
}

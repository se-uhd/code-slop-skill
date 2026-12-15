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
 * A push from a clone outside the project to the URL of a project remote, with the events of Claude Code and Codex.
 * The guard gives such a push to the user, because Git runs the hooks of that clone (ADR 016).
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

    private fun decision(
        client: String,
        command: String
    ): Any? = decide(client, command)?.get("permissionDecision")

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex"])
    fun `gives a push from a clone outside the project to the user, also one that a record of the project covers`(
        client: String
    ) {
        val base = reviews.head()
        check(remote.toFile().isDirectory)
        val reviewed = reviews.commit("src/app.sh", "echo two\n")
        reviews.record(base, reviewed)
        clone.write("src/app.sh", "echo two\n")
        clone.commit("feat: say two\n\n- Say two")

        val decided = decide(client, "git -C ${clone.root} push origin HEAD:main")

        assertThat(decided?.get("permissionDecision")).isEqualTo(if (client == "codex") "deny" else "ask")
        assertThat(decided?.get("permissionDecisionReason").toString()).contains(clone.root.toString())
    }

    @Test
    fun `asks about each outside push to a project remote, and leaves the push to another remote alone`() {
        val other = work.resolve("other.git")
        Files.createDirectories(other)
        Repository.bare(other)
        clone.git("remote", "add", "other", other.toString())
        reviews.repository.git("remote", "add", "gh", "git@example.invalid:se-uhd/repo.git")

        val pattern = decision("claude", "git -C ${clone.root} push origin 'refs/heads/*:refs/heads/*'")
        val every = decision("claude", "git -C ${clone.root} push --all origin")
        val combined = decision("claude", "git -C ${clone.root} commit --allow-empty -m x && git -C ${clone.root} push")
        val piped = decision("claude", "git -C ${clone.root} push origin HEAD:main 2>&1 | tail -3")
        val elsewhere = decision("claude", "git -C ${clone.root} push other main")
        val host = decision("claude", "git -C ${clone.root} push https://example.invalid/se-uhd/other main")

        assertThat(listOf(pattern, every, combined, piped)).containsOnly("ask")
        assertThat(elsewhere).isNull()
        assertThat(host).isNull()
    }

    @Test
    fun `O1 finds a push to a remote of the project in another form of its URL, and names a local one by its path`() {
        reviews.repository.git("remote", "add", "gh", "git@example.invalid:se-uhd/repo.git")
        clone.git("config", "url.$remote.insteadOf", "proj:")
        val link = Files.createSymbolicLink(work.resolve("link.git"), remote)
        val forms =
            listOf(
                "git -C ${clone.root} push https://EXAMPLE.invalid/se-uhd/repo main",
                "git -C ${clone.root} push ssh://git@example.invalid:22/se-uhd/repo.git main",
                "git -C ${clone.root} push proj: main",
                "git -C ${clone.root} push $link main",
                "cd ${clone.root} && git push file://$remote main"
            )

        val relative = decide("claude", "git -C ${clone.root} push ../remote.git main")
        val decisions = forms.map { decision("claude", it) } + relative?.get("permissionDecision")

        assertThat(decisions).containsOnly("ask")
        assertThat(relative?.get("permissionDecisionReason").toString()).contains(remote.toRealPath().toString())
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex"])
    fun `O2 asks about a push from a directory that is no repository yet, such as a clone of the same line`(
        client: String
    ) {
        val fresh = work.resolve("fresh")

        val made = decision(client, "git clone -q $remote $fresh && git -C $fresh push origin main")

        assertThat(made).isEqualTo(if (client == "codex") "deny" else "ask")
    }

    @Test
    fun `O3 asks about a push from a bare clone outside the project`() {
        val bare = work.resolve("bare.git")
        clone.git("clone", "-q", "--bare", clone.root.toString(), bare.toString())
        clone.git("-C", bare.toString(), "remote", "set-url", "origin", remote.toString())

        assertThat(decision("claude", "git -C $bare push origin main")).isEqualTo("ask")
    }

    @Test
    fun `O4 reads every push URL of a remote`() {
        val other = Files.createDirectories(work.resolve("other.git"))
        Repository.bare(other)
        clone.git("remote", "set-url", "origin", other.toString())
        clone.git("config", "--add", "remote.origin.pushurl", other.toString())
        val elsewhere = decision("claude", "git -C ${clone.root} push origin main")
        clone.git("config", "--add", "remote.origin.pushurl", remote.toString())

        assertThat(elsewhere).isNull()
        assertThat(decision("claude", "git -C ${clone.root} push origin main")).isEqualTo("ask")
    }

    @Test
    fun `O4 takes the remote of a push without one from the configuration of the branch and of the clone`() {
        val other = Files.createDirectories(work.resolve("other.git"))
        Repository.bare(other)
        clone.git("remote", "rename", "origin", "proj")
        clone.git("remote", "add", "origin", other.toString())
        val push = "git -C ${clone.root} push"
        val upstream = decision("claude", push)
        clone.git("config", "branch.main.remote", "origin")
        val elsewhere = decision("claude", push)
        clone.git("config", "remote.pushDefault", "proj")
        val pushDefault = decision("claude", push)
        clone.git("config", "--unset", "remote.pushDefault")
        clone.git("config", "branch.main.pushRemote", "proj")
        val pushRemote = decision("claude", push)

        assertThat(listOf(upstream, pushDefault, pushRemote)).containsOnly("ask")
        assertThat(elsewhere).isNull()
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "push --repo x origin main",
            "push --recurse-submodules no origin main",
            "push --receive-pack git-receive-pack origin main"
        ]
    )
    fun `O5 reads the remote of a push behind an option with a separate value`(arguments: String) {
        assertThat(decision("claude", "git -C ${clone.root} $arguments")).isEqualTo("ask")
    }

    @Test
    fun `O6 follows pushd, popd, and cd - to the directory of a push`() {
        val pushd = decide("claude", "pushd ${clone.root} && git push origin main")
        val popd = decide("claude", "cd ${clone.root} && pushd ${reviews.root} && popd && git push origin main")
        val back = decide("claude", "cd ${clone.root} && cd ${reviews.root} && cd - && git push origin main")

        assertThat(listOf(pushd, popd, back)).allSatisfy {
            assertThat(it?.get("permissionDecisionReason").toString()).contains(clone.root.toString())
        }
    }

    @Test
    fun `ends a change of the directory with its subshell, so that the push runs in the project`() {
        val pushed = decide("claude", "(cd ${clone.root}); git push origin HEAD:main")

        assertThat(pushed?.get("permissionDecision")).isEqualTo("ask")
        assertThat(pushed?.get("permissionDecisionReason").toString()).doesNotContain(clone.root.toString())
    }

    @Test
    fun `names the project remote of an outside push without the user information of its URL`() {
        reviews.repository.git("remote", "add", "gh", "https://example.invalid/se-uhd/repo.git")

        val decided = decide("claude", "git -C ${clone.root} push https://me:secret@example.invalid/se-uhd/repo main")

        assertThat(decided?.get("permissionDecision")).isEqualTo("ask")
        assertThat(decided?.get("permissionDecisionReason").toString())
            .contains("https://example.invalid/se-uhd/repo")
            .doesNotContain("secret")
    }

    @Test
    fun `O-N3 compares the paths of URLs without regard to case`() {
        reviews.repository.git("remote", "add", "gh", "git@example.invalid:Se-Uhd/Repo.git")

        assertThat(decision("claude", "git -C ${clone.root} push https://example.invalid/se-uhd/repo main"))
            .isEqualTo("ask")
    }
}

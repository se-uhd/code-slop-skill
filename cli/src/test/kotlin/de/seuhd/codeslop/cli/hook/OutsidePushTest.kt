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
        reviews.repository.git("remote", "add", "gh", "git@example.invalid:se-uhd/repo.git")
        clone.write("src/app.sh", "echo outside\n")
        clone.commit("feat: say outside\n\n- Say outside")

        val pattern = decide("claude", "git -C ${clone.root} push origin 'refs/heads/*:refs/heads/*'")
        val every = decide("claude", "git -C ${clone.root} push --all origin")
        val combined = decide("claude", "git -C ${clone.root} commit --allow-empty -m x && git -C ${clone.root} push")
        val elsewhere = decide("claude", "git -C ${clone.root} push other main")
        val host = decide("claude", "git -C ${clone.root} push https://example.invalid/se-uhd/other main")

        assertThat(listOf(pattern, every, combined).map { it?.get("permissionDecision") }).containsOnly("ask")
        assertThat(elsewhere).isNull()
        assertThat(host).isNull()
    }

    private fun uncovered() {
        clone.write("src/app.sh", "echo outside\n")
        clone.commit("feat: say outside\n\n- Say outside")
    }

    private fun decision(
        client: String,
        command: String
    ): Any? = decide(client, command)?.get("permissionDecision")

    @Test
    fun `O1 checks a push to a remote of the project in another form of its URL, and names a local one by its path`() {
        uncovered()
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

        assertThat(decisions).containsOnly("deny")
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
    fun `O3 checks a push from a bare clone outside the project`() {
        uncovered()
        val bare = work.resolve("bare.git")
        clone.git("clone", "-q", "--bare", clone.root.toString(), bare.toString())
        clone.git("-C", bare.toString(), "remote", "set-url", "origin", remote.toString())

        assertThat(decision("claude", "git -C $bare push origin main")).isEqualTo("deny")
    }

    @Test
    fun `O4 reads every push URL of a remote, and asks about a push that the configuration of the clone decides`() {
        uncovered()
        val other = Files.createDirectories(work.resolve("other.git"))
        Repository.bare(other)
        clone.git("remote", "set-url", "origin", other.toString())
        clone.git("config", "--add", "remote.origin.pushurl", other.toString())
        clone.git("config", "--add", "remote.origin.pushurl", remote.toString())
        val urls = decision("claude", "git -C ${clone.root} push origin main")
        clone.git("config", "remote.origin.push", "refs/heads/main:refs/heads/main")
        val configured = listOf("push origin", "push").map { decision("claude", "git -C ${clone.root} $it") }
        clone.git("config", "--unset", "remote.origin.push")
        clone.git("config", "push.default", "matching")
        val matching = decision("claude", "git -C ${clone.root} push origin")

        assertThat(urls).isEqualTo("deny")
        assertThat(configured + matching).containsOnly("ask")
    }

    @Test
    fun `O4 takes the push URL that Git takes after an empty value, and from the directories remotes and branches`() {
        uncovered()
        val other = Files.createDirectories(work.resolve("other.git"))
        Repository.bare(other)
        clone.git("config", "--add", "remote.origin.pushurl", other.toString())
        clone.git("config", "--add", "remote.origin.pushurl", "")
        Files.createDirectories(clone.root.resolve(".git/remotes"))
        Files.createDirectories(clone.root.resolve(".git/branches"))
        Files.writeString(clone.root.resolve(".git/remotes/x"), "URL: $remote\n")
        Files.writeString(clone.root.resolve(".git/branches/y"), "$remote\n")

        val decisions = listOf("origin", "x", "y").map { decision("claude", "git -C ${clone.root} push $it main") }

        assertThat(decisions).containsOnly("deny")
    }

    @Test
    fun `O4 checks a push to a URL of the line that pushInsteadOf turns into a URL of the project`() {
        uncovered()
        val other = Files.createDirectories(work.resolve("other.git"))
        Repository.bare(other)
        clone.git("config", "url.$remote.pushInsteadOf", "zz:")
        clone.git("config", "url.$other.insteadOf", "zz:")

        assertThat(decision("claude", "git -C ${clone.root} push zz: main")).isEqualTo("deny")
    }

    @Test
    fun `O4 asks about a push from a clone whose remotes Git cannot read`() {
        uncovered()
        val config = clone.root.resolve(".git/config")
        Files.writeString(config, Files.readString(config) + "[remote \"broken\"]\n\turl\n")

        assertThat(decision("claude", "git -C ${clone.root} push origin main")).isEqualTo("ask")
    }

    @Test
    fun `O4 takes the remote of a push without one from the configuration of the branch and of the clone`() {
        uncovered()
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

        assertThat(listOf(upstream, pushDefault, pushRemote)).containsOnly("deny")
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
        uncovered()

        assertThat(decision("claude", "git -C ${clone.root} $arguments")).isEqualTo("deny")
    }

    @Test
    fun `O6 follows pushd, popd, and cd - to the directory of a push`() {
        uncovered()

        val pushd = decision("claude", "pushd ${clone.root} && git push origin main")
        val popd = decision("claude", "cd ${clone.root} && pushd ${reviews.root} && popd && git push origin main")
        val back = decision("claude", "cd ${clone.root} && cd ${reviews.root} && cd - && git push origin main")

        assertThat(listOf(pushd, popd, back)).containsOnly("deny")
    }

    @Test
    fun `names the branch of the remote that a refspec writes by its full name`() {
        uncovered()

        val decided = decide("claude", "git -C ${clone.root} push origin HEAD:feature")

        assertThat(decided?.get("permissionDecisionReason").toString()).contains("refs/heads/feature")
    }

    @Test
    fun `asks about a push from a clone outside whose commits the project cannot fetch`() {
        val dir = work.resolve("sha256")
        reviews.repository.git("init", "-q", "-b", "main", "--object-format=sha256", dir.toString())
        val other =
            Repository(dir).apply {
                git("remote", "add", "origin", remote.toString())
                write("src/app.sh", "echo other\n")
                commit("feat: say other\n\n- Say other")
            }

        assertThat(decision("claude", "git -C ${other.root} push origin main")).isEqualTo("ask")
    }

    @Test
    fun `refuses an outside push from a branch that points to a ref of refs-code-slop`() {
        covered()
        clone.git("update-ref", "refs/code-slop/reviews/r", "HEAD")
        clone.git("symbolic-ref", "refs/heads/records", "refs/code-slop/reviews/r")

        assertThat(decision("claude", "git -C ${clone.root} push origin records:main")).isEqualTo("deny")
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex"])
    fun `O8 lets a covered push run in a pipeline with a command that reads its output`(client: String) {
        val base = reviews.head()
        check(remote.toFile().isDirectory)
        val reviewed = reviews.commit("src/app.sh", "echo two\n")
        reviews.record(base, reviewed)
        clone.write("src/app.sh", "echo two\n")
        clone.commit("feat: say two\n\n- Say two")

        val decided = decide(client, "git -C ${clone.root} push origin HEAD:main 2>&1 | tail -3")

        assertThat(decided?.get("permissionDecision")).isNull()
        assertThat(decided?.get("additionalContext")).isNotNull()
    }

    private fun covered() {
        val base = reviews.head()
        check(remote.toFile().isDirectory)
        val reviewed = reviews.commit("src/app.sh", "echo two\n")
        reviews.record(base, reviewed)
        clone.write("src/app.sh", "echo two\n")
        clone.commit("feat: say two\n\n- Say two")
    }

    @Test
    fun `ends a change of the directory with its subshell, so that the push runs in the project`() {
        covered()

        val pushed = decision("claude", "(cd ${clone.root}); git push origin HEAD:main")

        assertThat(pushed).isEqualTo("ask")
    }

    @Test
    fun `O-N2 counts a command of a pipeline with an output redirection as one that changes a repository`() {
        covered()
        val head = clone.git("rev-parse", "HEAD")

        val written =
            decision(
                "claude",
                "echo $head > ${clone.root}/.git/refs/heads/main && git -C ${clone.root} push origin main"
            )

        assertThat(written).isEqualTo("ask")
    }

    @Test
    fun `O-N3 compares the paths of URLs without regard to case`() {
        uncovered()
        reviews.repository.git("remote", "add", "gh", "git@example.invalid:Se-Uhd/Repo.git")

        assertThat(decision("claude", "git -C ${clone.root} push https://example.invalid/se-uhd/repo main"))
            .isEqualTo("deny")
    }
}

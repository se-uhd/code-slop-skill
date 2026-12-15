package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.json.Json
import de.seuhd.codeslop.cli.support.Repository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Files
import java.nio.file.Path

class GitHooksTest {
    @TempDir
    lateinit var work: Path

    private val repository by lazy { Repository(work.resolve("repo")) }

    /** A value of `core.hooksPath` that Git resolves to the `.githooks` directory of the main worktree. */
    enum class Form(
        val path: (Path) -> String
    ) {
        RELATIVE({ ".githooks" }),
        DOTTED({ "./.githooks/" }),
        ABSOLUTE({ it.resolve(".githooks").toString() }),
        HOME({ "~/" + Path.of(System.getenv("HOME")).toRealPath().relativize(it.resolve(".githooks")) })
    }

    @ParameterizedTest
    @MethodSource("clientsAndForms")
    fun `stays silent after a commit when the hooks path of Git names the hooks in any form`(
        client: String,
        form: Form
    ) {
        hooked()
        repository.git("config", "core.hooksPath", form.path(repository.root))

        assertThat(commit(client, repository.root)).isEqualTo(HookOutput(CheckResult.EXIT_CLEAN))
    }

    @ParameterizedTest
    @MethodSource("clientsAndForms")
    fun `stays silent after a commit in a worktree that runs its own hooks or those of the main worktree`(
        client: String,
        form: Form
    ) {
        hooked()
        repository.git("config", "core.hooksPath", form.path(repository.root))

        assertThat(commit(client, worktree("topic"))).isEqualTo(HookOutput(CheckResult.EXIT_CLEAN))
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex", "pi"])
    fun `names the hooks after a commit when the hooks path of Git names those of another repository`(client: String) {
        hooked()
        val other = Repository(work.resolve("other"))
        other.write(".githooks/commit-msg", "#!/bin/sh\n")
        repository.git("config", "core.hooksPath", other.root.resolve(".githooks").toString())

        val output = commit(client, repository.root)
        val note = (Json.parse(output.stdout) as Map<*, *>)["hookSpecificOutput"] as Map<*, *>

        assertThat(output.exitCode).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(note["additionalContext"].toString()).contains("core.hooksPath .githooks")
    }

    @Test
    fun `names the hooks when the hooks path of Git is unset, missing, or relative to another directory`() {
        hooked()
        Repository(work.resolve("other")).write(".githooks/commit-msg", "#!/bin/sh\n")
        val unset = GitHooks.notes(repository.root, Config.EMPTY)
        repository.git("config", "core.hooksPath", "hooks")
        val missing = GitHooks.notes(repository.root, Config.EMPTY)
        repository.git("config", "core.hooksPath", "../other/.githooks")
        val other = GitHooks.notes(repository.root, Config.EMPTY)

        assertThat(listOf(unset, missing, other)).allSatisfy { notes ->
            assertThat(notes).singleElement().asString().contains("core.hooksPath .githooks")
        }
    }

    @Test
    fun `reads the directory of the hooks from the configuration, and does not give a note without it`() {
        repository.write("hooks/commit-msg", "#!/bin/sh\n")
        repository.commit()
        val config = Config(mapOf("hook" to mapOf("git-hooks-path" to "hooks")))
        val unset = GitHooks.notes(repository.root, config)
        repository.git("config", "core.hooksPath", "hooks")

        assertThat(unset).singleElement().asString().contains("core.hooksPath hooks")
        assertThat(GitHooks.notes(repository.root, config)).isEmpty()
        assertThat(GitHooks.notes(repository.root, Config(mapOf("hook" to mapOf("git-hooks-path" to ""))))).isEmpty()
        assertThat(GitHooks.notes(repository.root, Config.EMPTY)).isEmpty()
    }

    @Test
    fun `counts the hooks of another worktree and the missing hooks of the main worktree as off`() {
        hooked()
        val first = worktree("first")
        val second = worktree("second")
        repository.git("config", "core.hooksPath", first.resolve(".githooks").toString())
        val other = GitHooks.notes(second, Config.EMPTY)
        val own = GitHooks.notes(first, Config.EMPTY)
        repository.git("config", "core.hooksPath", repository.root.resolve(".githooks").toString())
        repository.root
            .resolve(".githooks")
            .toFile()
            .deleteRecursively()

        assertThat(other).singleElement().asString().contains("core.hooksPath .githooks")
        assertThat(own).isEmpty()
        assertThat(GitHooks.notes(first, Config.EMPTY)).singleElement().asString().contains("core.hooksPath .githooks")
    }

    @Test
    fun `names the hooks of a directory outside a repository`() {
        val dir = Files.createDirectories(work.resolve("plain/.githooks")).parent

        assertThat(GitHooks.notes(dir, Config.EMPTY)).singleElement().asString().contains("core.hooksPath .githooks")
    }

    private fun hooked() {
        repository.write(".githooks/commit-msg", "#!/bin/sh\n")
        repository.commit()
    }

    private fun worktree(branch: String): Path {
        val dir = work.resolve(branch)
        repository.git("worktree", "add", "-q", "-b", branch, dir.toString())
        return dir.toRealPath()
    }

    private fun commit(
        client: String,
        cwd: Path
    ): HookOutput =
        Dispatcher(repository.root).handle(Events.parse(client, "post-tool-use-bash", cwd, command = "git commit"))

    private companion object {
        @JvmStatic
        fun clientsAndForms(): List<Arguments> =
            listOf("claude", "codex", "pi").flatMap { client -> Form.entries.map { Arguments.of(client, it) } }
    }
}

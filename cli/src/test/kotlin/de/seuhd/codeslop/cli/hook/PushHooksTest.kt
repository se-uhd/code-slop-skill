package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.support.Repository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Files
import java.nio.file.Path

/**
 * The commit with which `PushHooks` compares the `pre-push` hook and the runner of a push (ADR 016), in a repository
 * without an upstream branch. The remotes `origin` and `mirror` point to different commits, so the commit shows which
 * remote counts.
 */
class PushHooksTest {
    @TempDir
    lateinit var work: Path

    private val repository by lazy {
        Repository(work.resolve("repo")).apply {
            write(".githooks/pre-push", "#!/bin/sh\nexit 0\n")
            commit()
        }
    }

    private fun remotes(): Pair<String, String> {
        val origin = remote("origin")
        repository.write("src/app.sh", "echo mirrored\n")
        repository.commit()
        return origin to remote("mirror")
    }

    private fun remote(name: String): String {
        val bare = Files.createDirectories(work.resolve("$name.git"))
        Repository.bare(bare)
        repository.git("remote", "add", name, bare.toString())
        repository.git("push", "-q", name, "main")
        return repository.git("rev-parse", "refs/remotes/$name/main")
    }

    private fun reference(remote: String?): String? = PushHooks.reference(repository.root, ".githooks", remote)

    @ParameterizedTest
    @ValueSource(strings = ["branch.main.pushRemote", "remote.pushDefault", "branch.main.remote"])
    fun `takes the default branch of the remote that Git pushes to, before origin`(key: String) {
        val (origin, mirror) = remotes()
        repository.git("config", key, "mirror")

        assertThat(reference(null)).isEqualTo(mirror).isNotEqualTo(origin)
    }

    @Test
    fun `takes the default branch of origin for a push to no named remote`() {
        val (origin, mirror) = remotes()

        assertThat(reference(null)).isEqualTo(origin).isNotEqualTo(mirror)
    }

    @Test
    fun `names a runner of the layout that differs from the commit of the remote, which the vendored hook runs`() {
        val runner = ".claude/hooks/code-slop.sh"
        repository.write(runner, "#!/bin/sh\nexit 0\n").toFile().setExecutable(true)
        repository.root
            .resolve(".githooks/pre-push")
            .toFile()
            .setExecutable(true)
        repository.commit()
        repository.git("config", "core.hooksPath", ".githooks")
        remote("origin")
        val problem = { PushHooks.problem(repository.root, repository.root, Config.EMPTY, null) }

        val same = problem()
        Files.writeString(repository.root.resolve(runner), "#!/bin/sh\nexit 1\n")
        val changed = problem()

        assertThat(same).isNull()
        assertThat(changed).contains(runner)
    }

    @Test
    fun `takes the default branch of the remote whose URL the push names`() {
        val (origin, mirror) = remotes()

        assertThat(reference(work.resolve("mirror.git").toString())).isEqualTo(mirror).isNotEqualTo(origin)
    }
}

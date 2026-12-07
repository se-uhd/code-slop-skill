package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.support.Repository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Files
import java.nio.file.Path

/**
 * The commit whose hook `pre-push` counts for a push (ADR 016), in a repository without an upstream branch. The remote
 * `origin` and the remote `mirror` hold different commits with the hook, so the commit tells which remote counts.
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
    fun `takes the default branch of the remote whose URL the push names`() {
        val (origin, mirror) = remotes()

        assertThat(reference(work.resolve("mirror.git").toString())).isEqualTo(mirror).isNotEqualTo(origin)
    }

    @Test
    fun `takes the commit of an annotated tag that the default branch of the remote names`() {
        val (origin, _) = remotes()
        repository.git("tag", "-a", "-m", "release", "v1", origin)
        repository.git("update-ref", "refs/remotes/origin/main", repository.git("rev-parse", "v1"))

        assertThat(reference(null)).isEqualTo(origin)
    }
}

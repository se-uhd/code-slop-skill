package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.support.Repository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions

/** The snapshot of the working tree that a review of uncommitted work reads, and the refs that keep its commits. */
class SnapshotsTest {
    @TempDir
    lateinit var work: Path

    private val repository by lazy { Repository(work.resolve("repo")) }

    private fun files(tree: String): List<String> =
        repository.git("ls-tree", "-r", "-z", "--name-only", tree).split('\u0000').filter { it.isNotEmpty() }

    @Test
    fun `holds a staged and an untracked file whose names hold glob characters and a leading colon as themselves`() {
        repository.write("a.txt", "a\n")
        repository.commit()
        repository.write(":s*?[", "staged\n")
        repository.git("add", "--", ":(literal):s*?[")
        repository.write("sx[", "untracked\n")
        repository.write(":u*?[", "untracked\n")

        val snapshot = Snapshots(Trees(repository.root)).worktree()

        assertThat(files(snapshot.tree)).containsExactlyInAnyOrder("a.txt", ":s*?[")
        assertThat(files(snapshot.reviewed)).containsExactlyInAnyOrder("a.txt", ":s*?[", "sx[", ":u*?[")
    }

    @Test
    fun `adds files with their modes to a tree, and gives no tree for a blob that the repository lacks`() {
        repository.write("a.txt", "a\n")
        repository.commit()
        val tree = repository.git("rev-parse", "HEAD^{tree}")
        val blob = repository.git("hash-object", "-w", repository.write("b.sh", "echo b\n").toString())
        val snapshots = Snapshots(Trees(repository.root))

        val added = snapshots.withFiles(tree, listOf(Snapshots.File("bin/b.sh", "100755", blob)))
        val missing = snapshots.withFiles(tree, listOf(Snapshots.File("c.txt", "100644", "1".repeat(40))))

        assertThat(repository.git("ls-tree", "-r", checkNotNull(added)))
            .contains("100755 blob $blob\tbin/b.sh", "\ta.txt")
        assertThat(missing).isNull()
    }

    @Test
    fun `a hook that git update-ref runs gets the pathspec settings of the caller`() {
        repository.write("a.txt", "a\n")
        repository.commit()
        val seen = work.resolve("seen")
        val hooks = Files.createDirectories(work.resolve("hooks"))
        val hook = hooks.resolve("reference-transaction")
        Files.writeString(hook, "#!/bin/sh\necho \"${'$'}{GIT_LITERAL_PATHSPECS-unset}\" >> '$seen'\n")
        Files.setPosixFilePermissions(hook, PosixFilePermissions.fromString("rwxr-xr-x"))
        repository.git("config", "core.hooksPath", hooks.toString())

        Snapshots(Trees(repository.root)).updateRef("refs/code-slop/test", repository.git("rev-parse", "HEAD"))

        assertThat(Files.readAllLines(seen)).isNotEmpty().containsOnly("unset")
    }
}

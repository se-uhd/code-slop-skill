package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.util.Git
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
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

    private fun link(
        path: String,
        target: String
    ) {
        Files.createSymbolicLink(repository.root.resolve(path), Path.of(target))
    }

    @Test
    fun `holds a renamed file, a staged file that Git ignores, and a staged link without a target`() {
        repository.write(".gitignore", "bin/\n")
        repository.write("old.txt", "text\n".repeat(40))
        repository.commit()
        repository.git("mv", "old.txt", "new.txt")
        repository.write("bin/run.sh", "echo\n")
        link("broken", "missing")
        repository.git("add", "-f", "bin/run.sh", "broken")

        val snapshot = Snapshots(Trees(repository.root)).worktree()
        val fromFolder = Snapshots(Trees(repository.root.resolve("bin"))).worktree()

        assertThat(files(snapshot.tree)).containsExactlyInAnyOrder(".gitignore", "new.txt", "bin/run.sh", "broken")
        assertThat(fromFolder).isEqualTo(snapshot)
    }

    @Test
    fun `holds each untracked file beside a link to a folder, a link without a target, and a nested repository`() {
        repository.write("a.txt", "a\n")
        repository.commit()
        link("b-folder", "docs")
        link("c-broken", "missing")
        Repository(repository.root.resolve("d-nested")).also { it.write("d.txt", "d\n") }.commit()
        val text = repository.write("docs/e.txt", "e\n")

        val snapshot = Snapshots(Trees(repository.root)).worktree()

        assertThat(snapshot.untracked.keys).containsExactlyInAnyOrder("b-folder", "c-broken", "docs/e.txt")
        assertThat(snapshot.untracked["docs/e.txt"]).isEqualTo(repository.git("hash-object", text.toString()))
        assertThat(repository.git("cat-file", "-p", snapshot.untracked.getValue("b-folder"))).isEqualTo("docs")
        assertThat(files(snapshot.reviewed)).containsExactlyInAnyOrder("a.txt", "b-folder", "c-broken", "docs/e.txt")
    }

    @Test
    fun `holds the untracked, the changed, and the other files outside a sparse checkout`() {
        repository.write("src/a.txt", "a\n")
        listOf("other/absent.txt", "other/b.txt", "other/c.txt").forEach { repository.write(it, "b\n") }
        repository.commit()
        repository.git("sparse-checkout", "set", "src")
        repository.write("other/b.txt", "changed\n")
        link("other/c.txt", "b.txt")
        repository.write("other/new.txt", "new\n")

        val snapshot = Snapshots(Trees(repository.root)).worktree()

        assertThat(files(snapshot.reviewed))
            .containsExactlyInAnyOrder("src/a.txt", "other/absent.txt", "other/b.txt", "other/c.txt", "other/new.txt")
        assertThat(repository.git("show", "${snapshot.tree}:other/b.txt")).isEqualTo("changed")
        assertThat(repository.git("show", "${snapshot.tree}:other/c.txt")).isEqualTo("b.txt")
    }

    @Test
    fun `holds a file of an unfinished merge outside a sparse checkout`() {
        repository.write("src/a.txt", "a\n")
        repository.write("other/b.txt", "b\n")
        repository.commit()
        repository.git("branch", "side")
        listOf("side", "main").forEach { branch ->
            repository.git("checkout", "-q", branch)
            repository.write("other/b.txt", "$branch\n")
            repository.commit()
        }
        repository.git("sparse-checkout", "set", "src")
        assertThatThrownBy { repository.git("merge", "side") }.hasMessageContaining("other/b.txt")
        repository.write("other/b.txt", "main\n")

        val snapshot = Snapshots(Trees(repository.root)).worktree()

        assertThat(snapshot.tree).isEqualTo(repository.git("rev-parse", "HEAD^{tree}"))
    }

    @Test
    fun `holds the files of two renames of an unfinished merge outside a sparse checkout`() {
        repository.write("src/a.txt", "a\n")
        repository.write("other/b.txt", "b\n".repeat(20))
        repository.commit()
        repository.git("branch", "side")
        listOf("side", "main").forEach { branch ->
            repository.git("checkout", "-q", branch)
            repository.git("mv", "other/b.txt", "other/$branch.txt")
            repository.commit()
        }
        repository.git("sparse-checkout", "set", "src")
        assertThatThrownBy { repository.git("merge", "side") }.hasMessageContaining("other/b.txt")

        val snapshot = Snapshots(Trees(repository.root)).worktree()

        assertThat(files(snapshot.tree)).containsExactlyInAnyOrder("src/a.txt", "other/main.txt", "other/side.txt")
    }

    @Test
    fun `leaves out the secret and the ignored files of a folder in the place of a conflicted file`() {
        repository.write(".gitignore", "*.log\n")
        repository.write("src/a.txt", "a\n")
        repository.write("other/config", "b\n")
        repository.commit()
        repository.git("branch", "side")
        listOf("side", "main").forEach { branch ->
            repository.git("checkout", "-q", branch)
            repository.write("other/config", "$branch\n")
            repository.commit()
        }
        repository.git("sparse-checkout", "set", "src")
        assertThatThrownBy { repository.git("merge", "side") }.hasMessageContaining("other/config")
        Files.delete(repository.root.resolve("other/config"))
        listOf("main.txt", ".env", "debug.log").forEach { repository.write("other/config/$it", "x\n") }

        val snapshot = Snapshots(Trees(repository.root)).worktree()

        assertThat(files(snapshot.tree)).containsExactlyInAnyOrder(".gitignore", "src/a.txt")
        assertThat(snapshot.untracked).containsOnlyKeys("other/config/main.txt")
    }

    @Test
    fun `holds a submodule with a changed file in a folder that Git ignores`() {
        repository.write(".gitignore", "vendor/\n")
        val module = Repository(repository.root.resolve("vendor/lib"))
        module.write("main.txt", "main\n")
        module.commit()
        repository.git("add", "-f", "vendor/lib")
        repository.commit()
        module.write("main.txt", "changed\n")

        val snapshot = Snapshots(Trees(repository.root)).worktree()

        assertThat(files(snapshot.tree)).containsExactlyInAnyOrder(".gitignore", "vendor/lib")
    }

    @Test
    fun `keeps the name of a tracked file that is not valid UTF-8`() {
        repository.write("src/a.txt", "a\n")
        repository.commit()
        val entry = "100644 ${repository.git("rev-parse", "HEAD:src/a.txt")}\tother/caf\u00e9.txt\u0000"
        Git.exec(repository.root, listOf("update-index", "-z", "--index-info"), entry.toByteArray(Charsets.ISO_8859_1))
        repository.git("commit", "-q", "--no-verify", "-m", "test")
        assertThat(repository.git("ls-tree", "--name-only", "HEAD:other")).isEqualTo("\"caf\\351.txt\"")
        repository.git("sparse-checkout", "set", "src")
        repository.git("read-tree", "-m", "-u", "HEAD")

        val snapshot = Snapshots(Trees(repository.root)).worktree()

        assertThat(snapshot.tree).isEqualTo(repository.git("rev-parse", "HEAD^{tree}"))
    }

    @Test
    fun `leaves out an absent file of an unfinished merge with a name that is not valid UTF-8`() {
        repository.write("src/a.txt", "a\n")
        repository.commit()
        repository.git("sparse-checkout", "set", "src")
        val blob = repository.git("rev-parse", "HEAD:src/a.txt")
        val entries =
            (1..3).joinToString("") { "100644 $blob $it\tother/caf\u00e9.txt\u0000" }.toByteArray(Charsets.ISO_8859_1)
        Git.exec(repository.root, listOf("update-index", "-z", "--index-info"), entries)
        assertThat(repository.git("ls-files", "-u")).contains("caf\\351.txt")

        val snapshot = Snapshots(Trees(repository.root)).worktree()

        assertThat(files(snapshot.tree)).containsExactly("src/a.txt")
    }

    @Test
    fun `reads an ignore file outside a sparse checkout from the index`() {
        repository.write(".gitignore", "*.log\n")
        repository.write("src/a.txt", "a\n")
        repository.write("other/.gitignore", "build/\n!keep.log\n")
        repository.commit()
        repository.git("sparse-checkout", "set", "src")
        listOf("other/build/out.txt", "other/keep.log").forEach { repository.write(it, "x\n") }

        val snapshot = Snapshots(Trees(repository.root)).worktree()

        assertThat(snapshot.untracked).containsOnlyKeys("other/keep.log")
    }

    @Test
    fun `reads a folder in the place of a staged file or of a removed submodule as untracked files`() {
        repository.write(".gitignore", "*.log\n")
        listOf("former", "module").forEach { folder ->
            Repository(repository.root.resolve(folder)).also { it.write("main.txt", "main\n") }.commit()
        }
        repository.commit()
        repository.git("rm", "-q", "--cached", "former")
        repository.root
            .resolve("former/.git")
            .toFile()
            .deleteRecursively()
        Files.delete(repository.write("service", "file\n").also { repository.git("add", "service") })
        listOf("former/.env", "former/x.log", "service/.env", "service/new.txt").forEach { repository.write(it, "x\n") }

        val snapshot = Snapshots(Trees(repository.root)).worktree()

        assertThat(files(snapshot.tree)).containsExactlyInAnyOrder(".gitignore", "module")
        assertThat(snapshot.untracked.keys).containsExactlyInAnyOrder("former/main.txt", "service/new.txt")
    }

    @ParameterizedTest
    @ValueSource(strings = ["changed.txt", "staged.txt", "untracked.txt"])
    fun `fails with the name of a file that Git cannot read`(name: String) {
        repository.write("changed.txt", "a\n")
        repository.commit()
        repository.write("changed.txt", "new text\n")
        repository.write("staged.txt", "staged\n")
        repository.git("add", "staged.txt")
        repository.write("untracked.txt", "untracked\n")
        Files.setPosixFilePermissions(repository.root.resolve(name), emptySet())

        assertThatThrownBy { Snapshots(Trees(repository.root)).worktree() }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining(name)
    }

    @Test
    fun `leaves out the untracked secret files of rule 3 of review-repo, also in a folder`() {
        repository.write("a.txt", "a\n")
        repository.commit()
        val secrets =
            listOf(".env", ".env.local", "tls/server.pem", "tls/server.key", "tls/store.p12", "id_rsa", ".netrc")
                .plus(listOf("my-secrets.toml", "aws-credentials.json", "secrets.yaml", "secrets.xml", "secrets.txt"))
                .plus(listOf("secrets.sh", "secrets.env", "secrets.tf", "secret", "app.secret", ".env.secret.ts"))
        (secrets + "notes.txt").forEach { repository.write(it, "untracked\n") }
        repository.write("bin/show-secret", "#!/usr/bin/env python3\nprint(1)\n")

        val snapshot = Snapshots(Trees(repository.root)).worktree()

        assertThat(snapshot.untracked.keys).containsExactly("notes.txt")
        assertThat(files(snapshot.reviewed)).containsExactlyInAnyOrder("a.txt", "notes.txt")
    }

    @Test
    fun `holds untracked source code and Markdown with secret or credential in the name`() {
        repository.write("a.txt", "a\n")
        repository.commit()
        val sources =
            listOf("src/secret-store.kt", "src/credentials.py", "src/secret.go", "src/secret.TS", "src/secret.swift")
                .plus(listOf("web/credential.jsx", "docs/secrets.md"))
        sources.forEach { repository.write(it, "untracked\n") }

        val snapshot = Snapshots(Trees(repository.root)).worktree()

        assertThat(snapshot.untracked.keys).containsExactlyInAnyOrderElementsOf(sources)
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
        Files.writeString(hook, $$"#!/bin/sh\necho \"${GIT_LITERAL_PATHSPECS-unset}\" >> '$$seen'\n")
        Files.setPosixFilePermissions(hook, PosixFilePermissions.fromString("rwxr-xr-x"))
        repository.git("config", "core.hooksPath", hooks.toString())

        Snapshots(Trees(repository.root)).updateRef("refs/code-slop/test", repository.git("rev-parse", "HEAD"))

        assertThat(Files.readAllLines(seen)).isNotEmpty().containsOnly("unset")
    }
}

package de.seuhd.codeslop.cli.util

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions

class RepositoryPathsTest {
    @TempDir
    lateinit var work: Path

    private val root by lazy { Files.createDirectories(work.resolve("repo")).toRealPath() }
    private val outside by lazy { Files.createDirectories(work.resolve("outside")).toRealPath() }

    @Test
    fun `accepts a relative path and refuses an empty, an absolute, or a path with a dot segment`() {
        val refused = listOf("", "/etc/passwd", "../x", "a/../b", "./a", "a//b", "a/.", "a\\b", "a\u0000b")

        assertThat(RepositoryPaths.problem(".claude/skills/review-tests/SKILL.md")).isNull()
        assertThat(refused).allMatch { RepositoryPaths.problem(it) != null }
    }

    @Test
    fun `finds the first symbolic link on the way to a path`() {
        Files.createDirectories(root.resolve("a"))
        Files.createSymbolicLink(root.resolve("a/b"), outside)

        assertThat(RepositoryPaths.link(root, "a/b/c/d.md")).isEqualTo("a/b")
        assertThat(RepositoryPaths.link(root, "a/c/d.md")).isNull()
    }

    @Test
    fun `resolves a link inside the root and refuses one that leads out of it`() {
        Files.writeString(root.resolve("AGENTS.md"), "# Agents\n")
        Files.createSymbolicLink(root.resolve("CLAUDE.md"), root.resolve("AGENTS.md"))
        Files.createSymbolicLink(root.resolve("notes"), outside)
        Files.createSymbolicLink(root.resolve("dangling.md"), outside.resolve("missing.md"))

        assertThat(RepositoryPaths.resolve(root, "CLAUDE.md", "[key]")).isEqualTo(root.resolve("CLAUDE.md"))
        assertThat(RepositoryPaths.resolve(root, "new/file.md", "[key]")).isEqualTo(root.resolve("new/file.md"))
        listOf("notes/file.md", "dangling.md", "../outside/file.md").forEach { path ->
            assertThatThrownBy { RepositoryPaths.resolve(root, path, "[key]") }
                .isInstanceOf(UnsafePathException::class.java)
                .hasMessageContaining(path)
        }
    }

    @Test
    fun `writes through a link into its target and keeps the permissions of the file`() {
        val target = Files.writeString(root.resolve("AGENTS.md"), "old\n")
        Files.setPosixFilePermissions(target, PosixFilePermissions.fromString("rw-r-----"))
        val link = Files.createSymbolicLink(root.resolve("CLAUDE.md"), target)

        RepositoryPaths.write(link, "new\n")
        RepositoryPaths.write(root.resolve("dir/run.sh"), "#!/bin/sh\n", "rwxr-xr-x")

        assertThat(Files.isSymbolicLink(link)).isTrue()
        assertThat(Files.readString(target)).isEqualTo("new\n")
        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(target))).isEqualTo("rw-r-----")
        assertThat(Files.isExecutable(root.resolve("dir/run.sh"))).isTrue()
        Files.list(root).use { files ->
            assertThat(files.toList()).noneMatch { it.fileName.toString().endsWith(".tmp") }
        }
    }
}

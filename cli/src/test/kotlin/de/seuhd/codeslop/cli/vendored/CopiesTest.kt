package de.seuhd.codeslop.cli.vendored

import de.seuhd.codeslop.cli.util.UnsafePathException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class CopiesTest {
    @TempDir
    lateinit var work: Path

    private val root by lazy { Files.createDirectories(work.resolve("repo")) }
    private val outside by lazy { Files.createDirectories(work.resolve("outside")) }

    @Test
    fun `refuses to touch a path outside the root even when no check of the configuration saw it`() {
        val copies = Copies(root)
        Files.writeString(outside.resolve("kept.txt"), "kept\n")
        Files.createDirectories(root.resolve("nope"))
        Files.createSymbolicLink(root.resolve("link"), outside)

        assertThatThrownBy { copies.write("nope/../../outside/written.txt", "x\n") }
            .isInstanceOf(UnsafePathException::class.java)
        assertThatThrownBy {
            copies.delete(
                "nope/../../outside/kept.txt"
            )
        }.isInstanceOf(UnsafePathException::class.java)
        assertThatThrownBy { copies.write("link/written.txt", "x\n") }.isInstanceOf(UnsafePathException::class.java)
        assertThat(outside.resolve("written.txt")).doesNotExist()
        assertThat(outside.resolve("kept.txt")).hasContent("kept")
    }

    @Test
    fun `writes, lists, and deletes a copy below the root`() {
        val copies = Copies(root)

        copies.write(".claude/skills/review-tests/SKILL.md", "# review\n")

        assertThat(copies.list(".claude/skills")).containsExactly(".claude/skills/review-tests/SKILL.md")
        copies.delete(".claude/skills/review-tests/SKILL.md")
        assertThat(root.resolve(".claude")).doesNotExist()
    }

    @Test
    fun `writes a script executable and another copy not, below a root that a symbolic link names`() {
        val copies = Copies(Files.createSymbolicLink(work.resolve("link"), root))

        copies.write(".claude/hooks/code-slop.sh", "#!/bin/sh\nexit 0\n")
        copies.write(".claude/skills/review-tests/SKILL.md", "# review\n")

        assertThat(copies.list(".claude/hooks")).containsExactly(".claude/hooks/code-slop.sh")
        assertThat(Files.isExecutable(root.resolve(".claude/hooks/code-slop.sh"))).isTrue()
        assertThat(Files.isExecutable(root.resolve(".claude/skills/review-tests/SKILL.md"))).isFalse()
    }
}

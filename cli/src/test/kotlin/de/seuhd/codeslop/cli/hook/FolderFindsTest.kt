package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.hook.FolderWords.Reach
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.IOException
import java.nio.file.AccessDeniedException
import java.nio.file.FileVisitor
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path

/** The check of a find that writes from above the code-slop folder, while its entries change (ADR 016). */
class FolderFindsTest {
    @TempDir
    lateinit var work: Path

    private val root by lazy { work.toRealPath() }
    private val git by lazy { root.resolve(".git") }

    // ADR-016 find . -name '*.json' -delete from the worktree. Before the rest, the walk reports failure for the entry
    // session-s1.tmp of the folder, as when the hook of another session replaces that file
    private fun reach(
        file: String,
        failure: IOException = NoSuchFileException("session-s1.tmp")
    ): Reach {
        Files.createDirectories(git.resolve(file).parent)
        Files.writeString(git.resolve(file), "{}\n")
        val walk: (Path, FileVisitor<Path>) -> Unit = { start, visitor ->
            visitor.visitFileFailed(start.resolve("session-s1.tmp"), failure)
            Files.walkFileTree(start, visitor)
        }
        val finds = FolderFinds(git, FolderWords(git, "$root"), walk)

        return finds.reach(listOf(".", "-name", "*.json", "-delete"), root, writes = true)
    }

    @Test
    fun `asks about a find whose name test matches a record when another entry vanishes during the walk`() {
        assertThat(reach("code-slop/reviews/r1/record.json")).isEqualTo(Reach.MAYBE)
    }

    @Test
    fun `passes a find whose name test matches no remaining entry when another entry vanishes during the walk`() {
        assertThat(reach("code-slop/reviews/r1/report.md")).isEqualTo(Reach.NONE)
    }

    @Test
    fun `asks about a find whose walk fails on an entry that still exists, although no name matches`() {
        val denied = AccessDeniedException("session-s1.tmp")

        assertThat(reach("code-slop/reviews/r1/report.md", denied)).isEqualTo(Reach.MAYBE)
    }
}

package de.seuhd.codeslop.cli.util

import de.seuhd.codeslop.cli.support.begin
import de.seuhd.codeslop.cli.support.javaProcess
import de.seuhd.codeslop.cli.support.killedWhen
import de.seuhd.codeslop.cli.support.whileRunning
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.PosixFilePermissions
import java.time.Duration
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.io.path.readText

/**
 * Writes a file of a repository with a text of a given length, so that a test can end the JVM while it writes, or write
 * the file from two JVMs at once.
 */
object WriteRepositoryFile {
    /**
     * Writes the file of the first argument with as many characters as the second argument gives, as often as the
     * third argument gives, or once without a third argument.
     */
    @JvmStatic
    fun main(args: Array<String>) {
        val text = "x".repeat(args[1].toInt())
        repeat(args.getOrElse(2) { "1" }.toInt()) { RepositoryPaths.write(Path.of(args[0]), text) }
    }
}

class RepositoryPathsTest {
    @TempDir
    lateinit var work: Path

    private val root by lazy { Files.createDirectories(work.resolve("repo")).toRealPath() }
    private val outside by lazy { Files.createDirectories(work.resolve("outside")).toRealPath() }

    private fun names(): List<String> = Files.list(root).use { files -> files.map { "${it.fileName}" }.toList() }

    private fun permissions(file: Path): String = PosixFilePermissions.toString(Files.getPosixFilePermissions(file))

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

        assertThat(Files.isSymbolicLink(link)).isTrue()
        assertThat(Files.readString(target)).isEqualTo("new\n")
        assertThat(permissions(target)).isEqualTo("rw-r-----")
        Files.list(root).use { files ->
            assertThat(files.toList()).noneMatch { it.fileName.toString().endsWith(".tmp") }
        }
    }

    @Test
    fun `gives a file the permissions that the caller names, and a new file rw-r--r-- when the caller names none`() {
        val script = root.resolve("dir/run.sh")
        val table = root.resolve("a.csv")

        RepositoryPaths.write(script, "#!/bin/sh\n", "rwxr-xr-x")
        RepositoryPaths.write(table, "new")

        assertThat(permissions(script)).isEqualTo("rwxr-xr-x")
        assertThat(permissions(table)).isEqualTo("rw-r--r--")
    }

    @Test
    fun `leaves one temporary file after each killed write, which the next write removes`() {
        val file = Files.writeString(root.resolve("a.csv"), "old")
        val write = javaProcess(listOf(WriteRepositoryFile::class.java.name, "$file", "$LARGE"))
        val first = killed(write) { it != "a.csv" }
        val second = killed(write) { it != "a.csv" && it !in first }
        val left = names()

        RepositoryPaths.write(file, "new")

        assertThat(first).hasSize(1)
        assertThat(second).hasSize(1)
        assertThat(left).containsExactlyInAnyOrderElementsOf(listOf("a.csv") + second)
        assertThat(names()).containsExactly("a.csv")
        assertThat(file.readText()).isEqualTo("new")
    }

    @Test
    fun `keeps the temporary file of a write that holds its lock, and that write then ends with its whole text`() {
        val file = Files.writeString(root.resolve("a.csv"), "old")
        val other = javaProcess(listOf(WriteRepositoryFile::class.java.name, "$file", "$LARGE"))
        val run =
            (1..ATTEMPTS).firstNotNullOfOrNull {
                other
                    .whileRunning(root, TIMEOUT, { it != "a.csv" && locked(root.resolve(it)) }) {
                        RepositoryPaths.write(file, "new")
                        names()
                    }?.takeIf { [kept, _] -> kept.size == 2 }
            }

        assertThat(run?.second).isZero()
        assertThat(Files.size(file)).isEqualTo(LARGE.toLong())
        assertThat(file.readText().toSet()).containsExactly('x')
        assertThat(names()).containsExactly("a.csv")
    }

    @Test
    fun `holds no lock on the file after the write`() {
        val file = root.resolve("a.csv")

        RepositoryPaths.write(file, "new")

        FileChannel.open(file, StandardOpenOption.WRITE).use { channel ->
            assertThat(channel.tryLock()?.isValid).isTrue()
        }
    }

    @Test
    fun `two JVMs that write one file at once both succeed and leave one whole text`() {
        val file = Files.writeString(root.resolve("a.csv"), "old")
        val other = javaProcess(listOf(WriteRepositoryFile::class.java.name, "$file", "$SMALL", "$WRITES")).begin()

        val ended =
            other.use {
                val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT)
                while (other.handle.isAlive && System.nanoTime() < end) RepositoryPaths.write(file, "y".repeat(SMALL))
                other.finish(TIMEOUT)
            }

        assertThat(ended.code).describedAs(ended.error).isZero()
        assertThat(file.readText()).isIn("x".repeat(SMALL), "y".repeat(SMALL))
        assertThat(names()).containsExactly("a.csv")
    }

    @Test
    fun `threads of one JVM that write one file at once all succeed and leave one whole text`() {
        val file = Files.writeString(root.resolve("a.csv"), "old")
        val texts = listOf("a", "b", "c", "d").map { it.repeat(SMALL) }
        val writes =
            texts.map { text -> Callable { repeat(WRITES / texts.size) { RepositoryPaths.write(file, text) } } }
        val pool = Executors.newFixedThreadPool(texts.size)

        val ended =
            try {
                pool.invokeAll(writes, TIMEOUT, TimeUnit.SECONDS)
            } finally {
                pool.shutdownNow()
            }

        assertThat(ended).hasSize(texts.size).allSatisfy { assertThat(it).succeedsWithin(Duration.ZERO) }
        assertThat(file.readText()).isIn(texts)
        assertThat(names()).containsExactly("a.csv")
    }

    @Test
    fun `keeps a temporary file of another name pattern, such as one of release 2026-12_rev5`() {
        val file = root.resolve("a.csv")
        Files.writeString(root.resolve(".code-slop-17.tmp"), "rev5")

        RepositoryPaths.write(file, "new")

        assertThat(names()).containsExactlyInAnyOrder("a.csv", ".code-slop-17.tmp")
    }

    @Test
    fun `leaves no temporary file when the move onto the file fails`() {
        val blocked = Files.createDirectories(root.resolve("a.csv"))
        Files.writeString(blocked.resolve("inner"), "x")

        assertThatThrownBy { RepositoryPaths.write(blocked, "new") }.isInstanceOf(IOException::class.java)

        assertThat(names()).containsExactly("a.csv")
    }

    private fun locked(path: Path): Boolean =
        try {
            FileChannel.open(path, StandardOpenOption.READ).use { it.tryLock(0, Long.MAX_VALUE, true) == null }
        } catch (_: NoSuchFileException) {
            false
        }

    private fun killed(
        write: ProcessBuilder,
        left: (String) -> Boolean
    ): List<String> =
        (1..ATTEMPTS).firstNotNullOfOrNull { write.killedWhen(root, TIMEOUT, left).ifEmpty { null } }.orEmpty()

    private companion object {
        const val LARGE = 20_000_000
        const val SMALL = 10
        const val WRITES = 2_000
        const val ATTEMPTS = 5
        const val TIMEOUT = 60L
    }
}

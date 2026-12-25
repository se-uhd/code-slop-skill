package de.seuhd.codeslop

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.gradle.api.internal.TaskInternal
import org.gradle.testfixtures.ProjectBuilder
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.Callable
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * The install of the CLI jar into `build/libs`, from where the agent hooks of a checkout run it while a build can write
 * it again.
 */
class InstallJarTest {
    @TempDir
    lateinit var work: Path

    private val libs by lazy { work.resolve("libs") }

    private fun built(
        name: String,
        text: String
    ): Path = zip(name) { it.write(text.toByteArray()) }

    private fun zip(
        name: String,
        write: (ZipOutputStream) -> Unit
    ): Path {
        val jar = Files.createDirectories(work.resolve("shadow")).resolve(name)
        ZipOutputStream(Files.newOutputStream(jar)).use { out ->
            out.setLevel(Deflater.NO_COMPRESSION)
            out.putNextEntry(ZipEntry(ENTRY))
            write(out)
            out.closeEntry()
        }
        return jar
    }

    private fun content(jar: Path): String =
        ZipFile(jar.toFile()).use { zip -> zip.getInputStream(zip.getEntry(ENTRY)).use { String(it.readAllBytes()) } }

    private fun names(): List<String> = Files.list(libs).use { files -> files.map { it.fileName.toString() }.toList() }

    @Test
    fun `leaves the one jar of the last build version, the jars of other projects, and temporary files`() {
        InstallJar.install(built("code-slop-cli-1.jar", "1"), libs.resolve("code-slop-cli-1.jar"), PREFIX)
        Files.writeString(libs.resolve("code-slop-detekt-1.jar"), "detekt")
        Files.writeString(libs.resolve(".code-slop-cli123.tmp"), "a part of a jar")

        InstallJar.install(built("code-slop-cli-2.jar", "2"), libs.resolve("code-slop-cli-2.jar"), PREFIX)

        assertThat(names())
            .containsExactlyInAnyOrder("code-slop-cli-2.jar", "code-slop-detekt-1.jar", ".code-slop-cli123.tmp")
        assertThat(content(libs.resolve("code-slop-cli-2.jar"))).isEqualTo("2")
    }

    @Test
    fun `replaces the jar as a whole, so that a run that opened the old jar reads all of it`() {
        val target = libs.resolve("code-slop-cli-1.jar")
        val old = built("old.jar", "old jar")
        InstallJar.install(old, target, PREFIX)

        val read =
            Files.newByteChannel(target).use { channel ->
                InstallJar.install(built("new.jar", "new jar of another length"), target, PREFIX)
                ByteBuffer.allocate(BUFFER).also { channel.read(it) }
            }

        assertThat(read.array().copyOf(read.position())).isEqualTo(Files.readAllBytes(old))
        assertThat(content(target)).isEqualTo("new jar of another length")
        assertThat(names()).containsExactly("code-slop-cli-1.jar")
    }

    @Test
    fun `a run that opens the jar during an install reads the old jar or the new one, and never a part of one`() {
        val target = libs.resolve("code-slop-cli-1.jar")
        val old = built("old.jar", "old jar")
        InstallJar.install(old, target, PREFIX)
        val large = sized("large.jar", LARGE_MIB, 1)
        val installed = AtomicBoolean(false)
        val sizes =
            CompletableFuture.supplyAsync {
                buildSet { do add(Files.size(target)) while (!installed.get()) }
            }

        try {
            InstallJar.install(large, target, PREFIX)
        } finally {
            installed.set(true)
        }

        assertThat(sizes.join()).isNotEmpty().isSubsetOf(Files.size(old), Files.size(large))
    }

    @Test
    fun `fails on a jar that is no complete zip file, as while another build writes it, and keeps the installed jar`() {
        val target = libs.resolve("code-slop-cli-1.jar")
        InstallJar.install(built("old.jar", "old jar"), target, PREFIX)
        val whole = Files.readAllBytes(sized("whole.jar", 1, 1))
        val part = Files.write(work.resolve("shadow").resolve("part.jar"), whole.copyOf(whole.size / 2))

        assertThatThrownBy { InstallJar.install(part, target, PREFIX) }.isInstanceOf(IllegalStateException::class.java)
        assertThat(content(target)).isEqualTo("old jar")
        assertThat(names()).containsExactly("code-slop-cli-1.jar")
    }

    @Test
    fun `fails on a jar with the entries of one write and the central directory of another, and keeps the old jar`() {
        val target = libs.resolve("code-slop-cli-1.jar")
        InstallJar.install(built("old.jar", "old jar"), target, PREFIX)
        val first = Files.readAllBytes(built("first.jar", "a".repeat(STRIDE)))
        val second = Files.readAllBytes(built("second.jar", "b".repeat(STRIDE / 2)))
        val mixed = work.resolve("shadow").resolve("mixed.jar")
        Files.write(mixed, second + first.copyOfRange(second.size, first.size))

        assertThatThrownBy { InstallJar.install(mixed, target, PREFIX) }.isInstanceOf(IllegalStateException::class.java)
        assertThat(content(target)).isEqualTo("old jar")
        assertThat(names()).containsExactly("code-slop-cli-1.jar")
    }

    @Test
    fun `two installs of one jar at the same time both succeed and leave the one jar`() {
        val jars = listOf(sized("a.jar", RACE_MIB, 1), sized("b.jar", RACE_MIB, 2))
        val target = libs.resolve("code-slop-cli-1.jar")
        val barrier = CyclicBarrier(jars.size)
        val installs =
            jars.map { jar ->
                Callable {
                    barrier.await()
                    InstallJar.install(jar, target, PREFIX)
                }
            }

        val ended =
            Executors.newFixedThreadPool(jars.size).use { pool -> List(ROUNDS) { pool.invokeAll(installs) }.flatten() }

        assertThat(ended).hasSize(ROUNDS * jars.size).allSatisfy { assertThat(it).succeedsWithin(Duration.ZERO) }
        assertThat(names()).containsExactly("code-slop-cli-1.jar")
    }

    @Test
    fun `is not up to date while another jar of the prefix lies beside the target`() {
        val project = ProjectBuilder.builder().withProjectDir(work.resolve("project").toFile()).build()
        val task =
            project.tasks
                .register("installJar", InstallJar::class.java) {
                    jar.set(built("code-slop-cli-2.jar", "2").toFile())
                    target.set(libs.resolve("code-slop-cli-2.jar").toFile())
                    prefix.set(PREFIX)
                }.get()
        InstallJar.install(built("code-slop-cli-2.jar", "2"), libs.resolve("code-slop-cli-2.jar"), PREFIX)
        val spec = task.outputs.upToDateSpec
        val alone = spec.isSatisfiedBy(task as TaskInternal)
        Files.writeString(libs.resolve("code-slop-cli-1.jar"), "1")

        assertThat(alone).isTrue()
        assertThat(spec.isSatisfiedBy(task)).isFalse()
    }

    private fun sized(
        name: String,
        mebibytes: Int,
        fill: Byte
    ): Path = zip(name) { out -> repeat(mebibytes) { out.write(ByteArray(MEBIBYTE) { fill }) } }

    private companion object {
        const val PREFIX = "code-slop-cli"
        const val ENTRY = "content"
        const val STRIDE = 65_536
        const val BUFFER = 4096
        const val MEBIBYTE = 1 shl 20
        const val LARGE_MIB = 64
        const val RACE_MIB = 4
        const val ROUNDS = 100
    }
}

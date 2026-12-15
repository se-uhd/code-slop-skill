package de.seuhd.codeslop

import org.gradle.api.DefaultTask
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.zip.CRC32
import java.util.zip.CheckedInputStream
import java.util.zip.ZipFile

/**
 * Copies a jar in one atomic step into the folder from which the hooks of a checkout run it. A hook that starts the jar
 * during a build opens either the old or the new jar, never a partial one. The task then deletes the other jars with
 * [prefix] in that folder, so that the folder holds only the jar of the build version (ADR 020).
 */
@DisableCachingByDefault(because = "Gradle would unpack a jar from the build cache straight into the folder.")
abstract class InstallJar : DefaultTask() {
    /** The jar that the build wrote, such as the output of shadowJar. */
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val jar: RegularFileProperty

    /** The path of the jar in the folder, such as `build/libs/code-slop-cli-<version>.jar`. */
    @get:OutputFile
    abstract val target: RegularFileProperty

    /** The prefix of the file names of the project jars, such as `code-slop-cli`. */
    @get:Input
    abstract val prefix: Property<String>

    init {
        outputs.upToDateWhen { others(target.get().asFile.toPath(), prefix.get()).isEmpty() }
    }

    @TaskAction
    fun install() = install(jar.get().asFile.toPath(), target.get().asFile.toPath(), prefix.get())

    companion object {
        /**
         * Copies [jar] through a temporary file of its own to [target], then deletes the [others] for [target] and
         * [prefix]. The install fails if an entry of the copy does not match its checksum, as in a jar that another
         * build is writing.
         */
        fun install(
            jar: Path,
            target: Path,
            prefix: String
        ) {
            val folder = Files.createDirectories(target.toAbsolutePath().parent)
            val temporary = Files.createTempFile(folder, ".$prefix", ".tmp")
            try {
                Files.copy(jar, temporary, StandardCopyOption.REPLACE_EXISTING)
                val complete = runCatching { ZipFile(temporary.toFile()).use(::verify) }
                check(complete.isSuccess) {
                    "$jar is not a complete zip file (${complete.exceptionOrNull()?.message}), as happens while " +
                        "another build of the checkout writes it. Run the build again after that build ends."
                }
                Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } finally {
                Files.deleteIfExists(temporary)
            }
            others(target, prefix).forEach(Files::deleteIfExists)
        }

        // ADR-020 two builds that write a jar at the same time can leave the central directory of one and the entries
        // of the other, so each entry must match its checksum in the central directory
        private fun verify(zip: ZipFile) {
            for (entry in zip.entries()) {
                val checked = CheckedInputStream(zip.getInputStream(entry), CRC32())
                checked.use { it.transferTo(OutputStream.nullOutputStream()) }
                check(checked.checksum.value == entry.crc) { "${entry.name} does not match its checksum" }
            }
        }

        /**
         * The other jars with [prefix] next to [target]. The temporary files stay, since another install can use them.
         */
        fun others(
            target: Path,
            prefix: String
        ): List<Path> {
            val folder = target.toAbsolutePath().parent
            if (!Files.isDirectory(folder)) return emptyList()
            return Files.list(folder).use { files ->
                files
                    .filter { it.fileName != target.fileName }
                    .filter { it.fileName.toString().let { name -> name.startsWith(prefix) && name.endsWith(".jar") } }
                    .toList()
            }
        }
    }
}

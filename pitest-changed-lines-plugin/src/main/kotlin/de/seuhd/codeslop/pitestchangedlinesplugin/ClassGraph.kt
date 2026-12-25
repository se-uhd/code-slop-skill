package de.seuhd.codeslop.pitestchangedlinesplugin

import org.objectweb.asm.ClassReader
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.HexFormat
import kotlin.io.path.extension
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.io.path.isDirectory
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.readLines
import kotlin.io.path.walk

private const val CONSTANT_UTF8 = 1
private const val SERVICES = "META-INF/services"
private const val SERVICE_LOADER = "java/util/ServiceLoader"
private val NAME = Regex("""[\p{L}_$][\p{L}\p{N}_$]*(?:[./][\p{L}_$][\p{L}\p{N}_$]*)*""")
private val DESCRIPTOR = Regex("""L([\p{L}_$][\p{L}\p{N}_$]*(?:/[\p{L}_$][\p{L}\p{N}_$]*)*)[;<]""")

/**
 * The classes of the class folders of a project and the references between them. A class refers to each class that a
 * text of its constant pool names: a class, a descriptor, a signature, or a string constant. A class that names the
 * `ServiceLoader` refers to the implementations of the services that it names, or of all services when it names none.
 * Every class reaches the implementations of a service whose interface lies outside the project, which a library loads.
 */
class ClassGraph private constructor(
    /** The SHA-256 of each class file, by the internal name of the class. */
    val hashes: Map<String, String>,
    private val references: Map<String, Set<String>>,
    private val everywhere: Set<String>
) {
    private val reached = HashMap<String, Set<String>>()

    /** The classes that [start] reaches through the references, [start] included. */
    fun reach(start: String): Set<String> =
        reached.getOrPut(start) {
            val seen = LinkedHashSet<String>().apply { add(start) }
            seen += everywhere
            val queue = ArrayDeque(seen)
            while (queue.isNotEmpty()) {
                references[queue.removeFirst()].orEmpty().filter(seen::add).forEach(queue::addLast)
            }
            seen
        }

    companion object {
        /** Reads the class files and the service files of the [folders], which may hold resources as well. */
        fun read(folders: Collection<Path>): ClassGraph {
            val classes = HashMap<String, ByteArray>()
            val services = HashMap<String, MutableList<String>>()
            for (folder in folders.filter { it.isDirectory() }) {
                for (file in folder.walk().filter { it.extension == "class" }) {
                    classes[folder.relativize(file).invariantSeparatorsPathString.removeSuffix(".class")] =
                        Files.readAllBytes(file)
                }
                val serviceFolder = folder.resolve(SERVICES)
                if (!serviceFolder.isDirectory()) continue
                for (file in serviceFolder.listDirectoryEntries()) {
                    services.getOrPut(internal(file.name)) { ArrayList() } +=
                        file.readLines().map { internal(it.substringBefore('#').trim()) }
                }
            }
            return of(classes, services)
        }

        /** The graph of the [classes], by internal name, with the implementations of each service by its interface. */
        fun of(
            classes: Map<String, ByteArray>,
            services: Map<String, List<String>>
        ): ClassGraph {
            val digest = MessageDigest.getInstance("SHA-256")
            val hashes = classes.mapValues { [_, bytes] -> HexFormat.of().formatHex(digest.digest(bytes)) }
            val implementations =
                services.values
                    .flatten()
                    .filter { it in classes }
                    .toSet()
            val references =
                classes.mapValues { [name, bytes] ->
                    val named = names(bytes)
                    val loaded =
                        if (SERVICE_LOADER !in named) {
                            emptySet()
                        } else {
                            services
                                .filterKeys { it in named }
                                .values
                                .flatten()
                                .ifEmpty { implementations }
                        }
                    (named + loaded).filter { it in classes && it != name }.toSet()
                }
            val everywhere =
                services
                    .filterKeys { it !in classes }
                    .values
                    .flatten()
                    .filter { it in classes }
            return ClassGraph(hashes, references, everywhere.toSet())
        }

        // ADR-024 each name of a text of the constant pool with each of its prefixes, so that a nested name such as
        // `a.B.C` in the metadata of Kotlin names the class `a/B`, and each class of a descriptor, such as `a/B` in
        // `(ILa/B;)V`
        private fun names(bytes: ByteArray): Set<String> {
            val reader = ClassReader(bytes)
            val names = HashSet<String>()
            for (index in 1 until reader.itemCount) {
                val offset = reader.getItem(index)
                if (offset == 0 || reader.readByte(offset - 1) != CONSTANT_UTF8) continue
                val text = DataInputStream(ByteArrayInputStream(bytes).also { it.skip(offset.toLong()) }).readUTF()
                NAME.findAll(text).forEach { match ->
                    val name = match.value.replace('.', '/')
                    names += name
                    name.indices.filter { name[it] == '/' }.forEach { names += name.substring(0, it) }
                }
                DESCRIPTOR.findAll(text).forEach { names += it.groupValues[1] }
            }
            return names
        }

        private fun internal(name: String): String = name.replace('.', '/')
    }
}

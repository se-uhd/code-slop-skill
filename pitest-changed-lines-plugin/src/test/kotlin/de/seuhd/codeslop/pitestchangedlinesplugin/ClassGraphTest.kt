package de.seuhd.codeslop.pitestchangedlinesplugin

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.Opcodes
import java.nio.file.Files
import java.nio.file.Path

/**
 * The graph of the classes of class folders, as the history of the changed lines reads it: the classes that each class
 * reaches through the names of its constant pool and through the services that it loads.
 */
class ClassGraphTest {
    @TempDir
    lateinit var work: Path

    @Test
    fun `reaches the classes that a call, a descriptor, a string, or a nested name names, and their classes`() {
        val graph =
            ClassGraph.of(
                mapOf(
                    "a/A" to classFile("a/A", calls = listOf("a/B", "java/lang/Thread")),
                    "a/B" to classFile("a/B", descriptor = "(ILa/C;)V"),
                    "a/C" to classFile("a/C", strings = listOf("a.D")),
                    "a/D" to classFile("a/D", strings = listOf("see a.E.Inner#run")),
                    "a/E" to classFile("a/E"),
                    "a/X" to classFile("a/X")
                ),
                emptyMap()
            )

        assertThat(graph.reach("a/A")).containsExactlyInAnyOrder("a/A", "a/B", "a/C", "a/D", "a/E")
        assertThat(graph.reach("a/C")).containsExactlyInAnyOrder("a/C", "a/D", "a/E")
    }

    @Test
    fun `reaches the implementations of the services that a class loads, or of all services when it names none`() {
        val services = mapOf("a/I" to listOf("a/One"), "a/J" to listOf("a/Two"))
        val classes =
            mapOf(
                "a/Load" to classFile("a/Load", calls = listOf("java/util/ServiceLoader", "a/I")),
                "a/Helper" to classFile("a/Helper", calls = listOf("java/util/ServiceLoader")),
                "a/Name" to classFile("a/Name", calls = listOf("a/I")),
                "a/I" to classFile("a/I"),
                "a/J" to classFile("a/J"),
                "a/One" to classFile("a/One"),
                "a/Two" to classFile("a/Two")
            )

        val graph = ClassGraph.of(classes, services)

        assertThat(graph.reach("a/Load")).containsExactlyInAnyOrder("a/Load", "a/I", "a/One")
        assertThat(graph.reach("a/Helper")).containsExactlyInAnyOrder("a/Helper", "a/One", "a/Two")
        assertThat(graph.reach("a/Name")).containsExactlyInAnyOrder("a/Name", "a/I")
    }

    @Test
    fun `lets every class reach the implementations of a service whose interface a library holds`() {
        val classes = mapOf("a/Test" to classFile("a/Test"), "a/Plugin" to classFile("a/Plugin", calls = listOf("a/B")))

        val graph = ClassGraph.of(classes + ("a/B" to classFile("a/B")), mapOf("lib/Api" to listOf("a/Plugin")))

        assertThat(graph.reach("a/Test")).containsExactlyInAnyOrder("a/Test", "a/Plugin", "a/B")
    }

    @Test
    fun `reads the class files and the service files of the class folders and hashes each class file`() {
        val classes = Files.createDirectories(work.resolve("classes"))
        val resources = Files.createDirectories(work.resolve("resources/META-INF/services"))
        val load = classFile("a/Load", calls = listOf("java/util/ServiceLoader", "a/I"))
        write(classes.resolve("a/Load.class"), load)
        write(classes.resolve("a/One.class"), classFile("a/One"))
        write(classes.resolve("a/Two.class"), classFile("a/Two", strings = listOf("two")))
        Files.writeString(resources.resolve("a.I"), "# the implementations\na.One # the first\n\n")
        val jar = Files.writeString(work.resolve("library.jar"), "not a folder")

        val graph = ClassGraph.read(listOf(classes, work.resolve("resources"), jar, work.resolve("missing")))

        assertThat(graph.reach("a/Load")).containsExactlyInAnyOrder("a/Load", "a/One")
        assertThat(graph.hashes.keys).containsExactlyInAnyOrder("a/Load", "a/One", "a/Two")
        assertThat(graph.hashes.values).allMatch { it.matches(Regex("[0-9a-f]{64}")) }.doesNotHaveDuplicates()
        assertThat(
            ClassGraph.of(mapOf("a/Load" to load), emptyMap()).hashes
        ).containsEntry("a/Load", graph.hashes["a/Load"])
    }

    private fun write(
        file: Path,
        bytes: ByteArray
    ) {
        Files.createDirectories(file.parent)
        Files.write(file, bytes)
    }

    companion object {
        /** A class file of [name] with a method that calls a method of each of [calls] and loads each of [strings]. */
        fun classFile(
            name: String,
            calls: List<String> = emptyList(),
            strings: List<String> = emptyList(),
            descriptor: String = "()V"
        ): ByteArray {
            val writer = ClassWriter(ClassWriter.COMPUTE_MAXS)
            writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, name, null, "java/lang/Object", null)
            val method = writer.visitMethod(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "run", descriptor, null, null)
            method.visitCode()
            calls.forEach { method.visitMethodInsn(Opcodes.INVOKESTATIC, it, "run", "()V", false) }
            strings.forEach {
                method.visitLdcInsn(it)
                method.visitInsn(Opcodes.POP)
            }
            method.visitInsn(Opcodes.RETURN)
            method.visitMaxs(0, 0)
            method.visitEnd()
            writer.visitEnd()
            return writer.toByteArray()
        }
    }
}

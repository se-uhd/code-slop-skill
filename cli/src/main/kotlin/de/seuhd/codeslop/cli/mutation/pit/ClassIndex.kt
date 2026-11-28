package de.seuhd.codeslop.cli.mutation.pit

import java.lang.classfile.AccessFlags
import java.lang.classfile.Attributes
import java.lang.classfile.ClassFile
import java.lang.classfile.ClassModel
import java.lang.reflect.AccessFlag
import java.nio.file.Files
import java.nio.file.Path

/**
 * A class of a JVM build: its binary [name], such as `a.B$C`, and the [source] file that it comes from relative to the
 * root of the sources, such as `a/B.kt`. [test] says whether one of its methods is a JUnit test, and [shared] whether
 * code of another file can use it.
 */
data class CompiledClass(
    val name: String,
    val source: String?,
    val test: Boolean = false,
    val shared: Boolean = true
) {
    /** The top-level class that holds this class, such as `a.B` for `a.B$C`. */
    val topLevel: String get() = name.substringBefore('$')
}

/** The classes of a build by the source file that each of them comes from. */
class ClassIndex(
    classes: List<CompiledClass>
) {
    private val bySource = classes.filter { it.source != null }.groupBy { it.source.orEmpty() }
    private val topLevels = classes.map { it.topLevel }.toSet()

    /** The classes that come from [source], a path relative to the root of the sources. */
    fun ofSource(source: String): List<CompiledClass> = bySource[source].orEmpty()

    fun hasTopLevel(name: String): Boolean = name in topLevels

    companion object {
        private const val JUNIT = "Lorg/junit/"

        /** Reads the class files under each of [dirs], of which a missing one adds no class. */
        fun read(dirs: List<Path>): ClassIndex =
            ClassIndex(
                dirs
                    .filter { Files.isDirectory(it) }
                    .flatMap { dir ->
                        Files.walk(dir).use { paths ->
                            paths.filter { it.fileName.toString().endsWith(".class") }.toList()
                        }
                    }.mapNotNull { read(Files.readAllBytes(it)) }
            )

        /** The class of the class file [bytes], or null for `module-info` and `package-info`. */
        fun read(bytes: ByteArray): CompiledClass? {
            val model = ClassFile.of().parse(bytes)
            val internalName = model.thisClass().asInternalName()
            if (internalName.substringAfterLast('/').endsWith("-info")) return null
            val directory = internalName.substringBeforeLast('/', "")
            val source =
                model.findAttribute(Attributes.sourceFile()).map { attribute ->
                    listOf(directory, attribute.sourceFile().stringValue()).filter { it.isNotEmpty() }.joinToString("/")
                }
            return CompiledClass(internalName.replace('/', '.'), source.orElse(null), test(model), shared(model))
        }

        private fun test(model: ClassModel): Boolean =
            model.methods().any { method ->
                method
                    .findAttribute(Attributes.runtimeVisibleAnnotations())
                    .map { attribute ->
                        attribute.annotations().any { it.className().stringValue().startsWith(JUNIT) }
                    }.orElse(false)
            }

        private fun shared(model: ClassModel): Boolean =
            model.flags().has(AccessFlag.PUBLIC) &&
                (
                    model.methods().any { visible(it.flags()) && it.methodName().stringValue() != "<clinit>" } ||
                        model.fields().any { visible(it.flags()) }
                )

        private fun visible(flags: AccessFlags): Boolean =
            !flags.has(AccessFlag.PRIVATE) && !flags.has(AccessFlag.SYNTHETIC)
    }
}

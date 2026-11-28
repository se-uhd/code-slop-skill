package de.seuhd.codeslop.cli.mutation.pit

import de.seuhd.codeslop.cli.mutation.Mutant
import java.lang.classfile.AccessFlags
import java.lang.classfile.Attributes
import java.lang.classfile.ClassFile
import java.lang.classfile.ClassModel
import java.lang.classfile.constantpool.ClassEntry
import java.lang.reflect.AccessFlag
import java.nio.file.Files
import java.nio.file.Path

/**
 * A class of a JVM build: its binary [name], such as `a.B$C`, and its [source] file relative to the root of the
 * sources, such as `a/B.kt`. [test] says whether one of its methods is a JUnit test, and [shared] whether code of
 * another file can use it. [supertypes] are its superclass and interfaces, and [references] the classes it names.
 */
data class CompiledClass(
    val name: String,
    val source: String?,
    val test: Boolean = false,
    val shared: Boolean = true,
    val supertypes: List<String> = emptyList(),
    val references: Set<String> = emptySet()
) {
    /** The top-level class that holds this class, such as `a.B` for `a.B$C`. */
    val topLevel: String get() = name.substringBefore('$')
}

/**
 * The classes of a build by the source file that each of them comes from. A class comes from the file of its top-level
 * class: Kotlin names the class of a lambda inlined into `a.B` `a.B$f$$inlined$g$1`, and its source file is that of
 * the inline function `g`.
 */
class ClassIndex(
    classes: List<CompiledClass>
) {
    private val byName = classes.associateBy { it.name }
    private val bySource = classes.groupBy { sourceOf(it.name) }.filterKeys { it != null }

    /** The names of the top-level classes of the build. */
    val topLevels: Set<String> = classes.map { it.topLevel }.toSet()

    /** The classes that come from [source], a path relative to the root of the sources. */
    fun ofSource(source: String): List<CompiledClass> = bySource[source].orEmpty()

    /** The source file of the class [name], which is that of its top-level class when the build has it. */
    fun sourceOf(name: String): String? = byName[name.substringBefore('$')]?.source ?: byName[name]?.source

    fun hasTopLevel(name: String): Boolean = name in topLevels

    /** The classes of the build that [name] holds: the class itself and its nested classes. */
    fun within(name: String): List<CompiledClass> = byName.values.filter { it.topLevel == name }

    /** The classes of the source file of the class that [mutant] mutates, or of its file without that class. */
    fun classesOf(mutant: Mutant): List<String> = ofSource(mutant.unit?.let(::sourceOf) ?: mutant.file).map { it.name }

    /** The top-level classes that [mutant] mutates. */
    fun topLevelsOf(mutant: Mutant): List<String> =
        mutant.unit?.let { listOf(it.substringBefore('$')) } ?: ofSource(mutant.file).map { it.topLevel }

    /** The classes of the build that extend or implement one of [types], directly or through other classes. */
    fun subtypesOf(types: Set<String>): List<CompiledClass> =
        byName.values.filter { inherits(it, types, mutableSetOf()) }

    private fun inherits(
        type: CompiledClass,
        types: Set<String>,
        seen: MutableSet<String>
    ): Boolean =
        type.supertypes.any { supertype ->
            supertype in types || (seen.add(supertype) && byName[supertype]?.let { inherits(it, types, seen) } == true)
        }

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
            val name = internalName.replace('/', '.')
            val supertypes = model.superclass().map { listOf(it) }.orElse(emptyList()) + model.interfaces()
            val references =
                model
                    .constantPool()
                    .filterIsInstance<ClassEntry>()
                    .mapNotNull(::referenced)
                    .toSet()
            return CompiledClass(
                name,
                source.orElse(null),
                test(model),
                shared(model),
                supertypes.map(::binaryName),
                references - name
            )
        }

        private fun binaryName(entry: ClassEntry): String = entry.asInternalName().replace('/', '.')

        private fun referenced(entry: ClassEntry): String? {
            val name = entry.asInternalName().trimStart('[')
            return when {
                name == entry.asInternalName() -> binaryName(entry)
                name.startsWith('L') && name.endsWith(';') -> name.substring(1, name.length - 1).replace('/', '.')
                else -> null
            }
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

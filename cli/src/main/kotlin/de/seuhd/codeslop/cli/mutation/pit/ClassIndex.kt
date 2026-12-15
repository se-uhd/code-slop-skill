package de.seuhd.codeslop.cli.mutation.pit

import de.seuhd.codeslop.cli.mutation.Mutant
import java.nio.file.Files
import java.nio.file.Path

/**
 * A compiled JVM class with its binary [name], such as `a.B$C`, and its [source] file relative to the source root,
 * such as `a/B.kt`. [test] is true when one of its methods is a JUnit test, and [shared] when code in another file
 * can use it. [supertypes] are its superclass and interfaces, [references] the classes that it names, and [size] the
 * size of its class file in bytes.
 */
data class CompiledClass(
    val name: String,
    val source: String?,
    val test: Boolean = false,
    val shared: Boolean = true,
    val supertypes: List<String> = emptyList(),
    val references: Set<String> = emptySet(),
    val size: Int = 0
) {
    /** The top-level class that holds this class, such as `a.B` for `a.B$C`. */
    val topLevel: String get() = name.substringBefore('$')
}

/**
 * The classes of a build, grouped by source file. A class belongs to the source file of its top-level class, because
 * Kotlin names a lambda class inlined into `a.B` as `a.B$f$$inlined$g$1` and gives it the source file of the inline
 * function `g`.
 */
class ClassIndex(
    classes: List<CompiledClass>
) {
    private val byName = classes.associateBy { it.name }
    private val bySource = classes.groupBy { sourceOf(it.name) }.filterKeys { it != null }

    /** The names of the top-level classes in the build. */
    val topLevels: Set<String> = classes.map { it.topLevel }.toSet()

    /** The classes compiled from [source], a path relative to the source root. */
    fun ofSource(source: String): List<CompiledClass> = bySource[source].orEmpty()

    /** The source file of the class [name], taken from its top-level class if the build contains that class. */
    fun sourceOf(name: String): String? = byName[name.substringBefore('$')]?.source ?: byName[name]?.source

    fun hasTopLevel(name: String): Boolean = name in topLevels

    /** The top-level class [name] and its nested classes. */
    fun within(name: String): List<CompiledClass> = byName.values.filter { it.topLevel == name }

    /** The classes in the source file of the class that [mutant] mutates, or in [Mutant.file] if that is unknown. */
    fun classesOf(mutant: Mutant): List<String> = ofSource(mutant.unit?.let(::sourceOf) ?: mutant.file).map { it.name }

    /** The top-level classes that [mutant] mutates. */
    fun topLevelsOf(mutant: Mutant): List<String> =
        mutant.unit?.let { listOf(it.substringBefore('$')) } ?: ofSource(mutant.file).map { it.topLevel }

    /** The classes in the build that extend or implement one of [types], directly or through other classes. */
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

        /** Reads the class files under [dirs] and skips a directory that does not exist. */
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

        /** The class that the class file [bytes] defines, or null for `module-info` and `package-info`. */
        fun read(bytes: ByteArray): CompiledClass? {
            val model = ClassFileModel.parse(bytes)
            val internalName = model.name
            if (internalName.substringAfterLast('/').endsWith("-info")) return null
            val directory = internalName.substringBeforeLast('/', "")
            val source = model.sourceFile?.let { listOf(directory, it).filter(String::isNotEmpty).joinToString("/") }
            val name = binaryName(internalName)
            val supertypes = listOfNotNull(model.superclass) + model.interfaces
            return CompiledClass(
                name,
                source,
                model.methods.any { method -> method.annotations.any { it.startsWith(JUNIT) } },
                shared(model),
                supertypes.map(::binaryName),
                model.classEntries.mapNotNull(::referenced).toSet() - name,
                bytes.size
            )
        }

        private fun binaryName(internalName: String): String = internalName.replace('/', '.')

        private fun referenced(internalName: String): String? {
            val name = internalName.trimStart('[')
            return when {
                name == internalName -> binaryName(internalName)
                name.startsWith('L') && name.endsWith(';') -> binaryName(name.substring(1, name.length - 1))
                else -> null
            }
        }

        private fun shared(model: ClassFileModel): Boolean =
            model.access and ClassFileModel.PUBLIC != 0 &&
                (
                    model.methods.any { visible(it) && it.name != "<clinit>" } ||
                        model.fields.any(::visible)
                )

        private fun visible(member: ClassFileModel.Member): Boolean =
            member.access and (ClassFileModel.PRIVATE or ClassFileModel.SYNTHETIC) == 0
    }
}

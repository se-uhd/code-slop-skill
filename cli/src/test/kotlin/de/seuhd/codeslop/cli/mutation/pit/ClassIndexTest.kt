package de.seuhd.codeslop.cli.mutation.pit

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.lang.classfile.AccessFlags
import java.lang.classfile.AnnotationElement
import java.lang.classfile.AnnotationValue
import java.lang.classfile.Attributes
import java.lang.classfile.ClassBuilder
import java.lang.classfile.ClassFile
import java.lang.classfile.ClassModel
import java.lang.classfile.attribute.ModuleAttribute
import java.lang.classfile.attribute.RuntimeVisibleAnnotationsAttribute
import java.lang.classfile.attribute.SourceFileAttribute
import java.lang.classfile.constantpool.ClassEntry
import java.lang.constant.ClassDesc
import java.lang.constant.ConstantDescs
import java.lang.constant.MethodTypeDesc
import java.lang.constant.ModuleDesc
import java.lang.reflect.AccessFlag
import java.net.URI
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.lang.classfile.Annotation as ClassAnnotation

class ClassIndexTest {
    private companion object {
        const val OBJECT = "java.lang.Object"
        const val MANY = 100
        const val FIRST_CONSTANT_TAG = 10
        const val UNUSED_TAG: Byte = 2
    }

    @TempDir
    lateinit var work: Path

    private val noArguments = MethodTypeDesc.of(ConstantDescs.CD_void)

    private fun bytes(
        name: String,
        source: String? = "B.kt",
        flags: Int = ClassFile.ACC_PUBLIC,
        members: (ClassBuilder) -> Unit = {}
    ): ByteArray =
        ClassFile.of().build(ClassDesc.of(name)) { builder ->
            builder.withFlags(flags)
            if (source != null) builder.with(SourceFileAttribute.of(source))
            members(builder)
        }

    private fun method(
        builder: ClassBuilder,
        name: String,
        flags: Int,
        annotation: String? = null
    ) {
        builder.withMethod(name, noArguments, flags) { method ->
            if (annotation != null) {
                method.with(RuntimeVisibleAnnotationsAttribute.of(ClassAnnotation.of(ClassDesc.of(annotation))))
            }
            method.withCode { it.return_() }
        }
    }

    @Test
    fun `names a class by its binary name and its source file in the directory of its package`() {
        val file = bytes($$"a.b.Outer$Inner", source = "Outer.kt")
        val nested = ClassIndex.read(file)
        val unnamed = ClassIndex.read(bytes("Top", source = "Top.kt"))

        assertThat(nested)
            .isEqualTo(
                CompiledClass(
                    $$"a.b.Outer$Inner",
                    "a/b/Outer.kt",
                    test = false,
                    shared = false,
                    supertypes = listOf(OBJECT),
                    references = setOf(OBJECT),
                    size = file.size
                )
            )
        assertThat(nested?.topLevel).isEqualTo("a.b.Outer")
        assertThat(unnamed?.source).isEqualTo("Top.kt")
        assertThat(ClassIndex.read(bytes("a.NoSource", source = null))?.source).isNull()
    }

    @Test
    fun `finds a test by a JUnit annotation on one of its methods`() {
        val jupiter = bytes("a.T") { method(it, "x", ClassFile.ACC_PUBLIC, "org.junit.jupiter.api.Test") }
        val other = bytes("a.U") { method(it, "x", ClassFile.ACC_PUBLIC, "kotlin.Deprecated") }

        assertThat(ClassIndex.read(jupiter)?.test).isTrue()
        assertThat(ClassIndex.read(other)?.test).isFalse()
        assertThat(ClassIndex.read(bytes("a.V") { method(it, "x", ClassFile.ACC_PUBLIC) })?.test).isFalse()
    }

    @Test
    fun `shares a public class only with a member that is neither private nor synthetic`() {
        val public = ClassFile.ACC_PUBLIC
        val shared = bytes("a.Shared") { method(it, "use", public) }
        val field = bytes("a.Field") { it.withField("value", ConstantDescs.CD_int, public) }
        val facade =
            bytes("a.FileKt") {
                method(it, "helper", ClassFile.ACC_PRIVATE or ClassFile.ACC_STATIC)
                method(it, $$"access$helper", public or ClassFile.ACC_STATIC or ClassFile.ACC_SYNTHETIC)
                method(it, "<clinit>", ClassFile.ACC_STATIC)
                it.withField("cache", ConstantDescs.CD_int, ClassFile.ACC_PRIVATE)
            }
        val filePrivate = bytes("a.FilePrivate", flags = 0) { method(it, "use", public) }

        assertThat(listOf(shared, field, facade, filePrivate).map { ClassIndex.read(it)?.shared })
            .containsExactly(true, true, false, false)
    }

    @Test
    fun `reads the class files of directories, without module-info and other files, and skips a missing directory`() {
        val classes = Files.createDirectories(work.resolve("classes/a"))
        Files.write(classes.resolve("B.class"), bytes("a.B"))
        Files.write(classes.resolve($$"B$C.class"), bytes($$"a.B$C"))
        val module = ModuleAttribute.of(ModuleDesc.of("probe")) { it.moduleFlags(AccessFlag.OPEN) }
        Files.write(work.resolve("classes/module-info.class"), ClassFile.of().buildModule(module))
        Files.writeString(classes.resolve("notes.txt"), "no class")

        val index = ClassIndex.read(listOf(work.resolve("classes"), work.resolve("missing")))

        assertThat(index.ofSource("a/B.kt").map { it.name }).containsExactlyInAnyOrder("a.B", $$"a.B$C")
        assertThat(index.ofSource("a/C.kt")).isEmpty()
        assertThat(index.hasTopLevel("a.B")).isTrue()
        assertThat(index.hasTopLevel("a.C")).isFalse()
    }

    @Test
    fun `reads the superclass, the interfaces, and the classes that a class names, also as the elements of arrays`() {
        val bytes =
            ClassFile.of().build(ClassDesc.of("a.Sub")) { builder ->
                builder.withSuperclass(ClassDesc.of("a.Base"))
                builder.withInterfaceSymbols(ClassDesc.of("a.Contract"))
                builder.withMethod("use", noArguments, ClassFile.ACC_PUBLIC) { method ->
                    method.withCode { code ->
                        code.new_(ClassDesc.of("a.Used"))
                        code.checkcast(ClassDesc.ofDescriptor("[[La/Element;"))
                        code.checkcast(ClassDesc.ofDescriptor("[I"))
                        code.return_()
                    }
                }
            }

        val compiled = ClassIndex.read(bytes)

        assertThat(compiled?.supertypes).containsExactly("a.Base", "a.Contract")
        assertThat(compiled?.references).containsExactlyInAnyOrder("a.Base", "a.Contract", "a.Used", "a.Element")
    }

    @Test
    fun `puts a class in the source file of its top-level class, when the build has that class`() {
        val index =
            ClassIndex(
                listOf(
                    CompiledClass("a.B", "a/B.kt"),
                    CompiledClass($$$"a.B$f$$inlined$sortedBy$1", "a/Comparisons.kt"),
                    CompiledClass("c.D$1", "c/Other.kt")
                )
            )

        assertThat(index.ofSource("a/B.kt").map { it.name }).containsExactly("a.B", $$$"a.B$f$$inlined$sortedBy$1")
        assertThat(index.ofSource("a/Comparisons.kt")).isEmpty()
        assertThat(index.sourceOf("c.D$1")).isEqualTo("c/Other.kt")
        assertThat(index.sourceOf("e.Missing")).isNull()
        assertThat(index.within("a.B")).hasSize(2)
    }

    @Test
    fun `finds the classes that extend or implement a type through other classes of the build`() {
        val index =
            ClassIndex(
                listOf(
                    CompiledClass("a.Contract", "a/Contract.kt"),
                    CompiledClass("a.Base", "a/Base.kt", supertypes = listOf(OBJECT, "a.Contract")),
                    CompiledClass("a.Sub", "a/Sub.kt", supertypes = listOf("a.Base")),
                    CompiledClass("a.Cycle", "a/Cycle.kt", supertypes = listOf("a.Loop")),
                    CompiledClass("a.Loop", "a/Loop.kt", supertypes = listOf("a.Cycle"))
                )
            )

        assertThat(index.subtypesOf(setOf("a.Contract")).map { it.name }).containsExactlyInAnyOrder("a.Base", "a.Sub")
        assertThat(index.subtypesOf(setOf("a.Other"))).isEmpty()
    }

    @Test
    fun `reads a class that the Kotlin compiler wrote`() {
        val dir =
            Path.of(
                ClassIndexTest::class.java.protectionDomain.codeSource.location
                    .toURI()
            )
        val file = dir.resolve(ClassIndexTest::class.java.name.replace('.', '/') + ".class")

        val compiled = ClassIndex.read(Files.readAllBytes(file))

        assertThat(compiled?.source).isEqualTo("de/seuhd/codeslop/cli/mutation/pit/ClassIndexTest.kt")
        assertThat(compiled?.test).isTrue()
        assertThat(compiled?.size?.toLong()).isEqualTo(Files.size(file))
    }

    @Test
    fun `reads each class of the build and of the JDK as the class-file API of the JDK does`() {
        val jdk = FileSystems.getFileSystem(URI.create("jrt:/")).getPath("modules", "java.base")
        val files =
            listOf(ClassIndex::class.java, ClassIndexTest::class.java)
                .map {
                    Path.of(
                        it.protectionDomain.codeSource.location
                            .toURI()
                    )
                }.flatMap { dir -> Files.walk(dir).use { paths -> paths.filter(::isClass).toList() } } +
                listOf("java/lang/Math.class", "java/lang/invoke/MethodHandles.class", "module-info.class")
                    .map(jdk::resolve)

        assertThat(files).hasSizeGreaterThan(MANY)
        files.forEach { file ->
            val bytes = Files.readAllBytes(file)
            assertThat(ClassIndex.read(bytes)).describedAs(file.toString()).isEqualTo(oracle(bytes))
        }
    }

    @Test
    fun `reads past the annotations of a method with each kind of element value`() {
        val values =
            listOf(
                AnnotationValue.ofInt(1),
                AnnotationValue.ofLong(2),
                AnnotationValue.ofDouble(3.0),
                AnnotationValue.ofString("s"),
                AnnotationValue.ofEnum(ClassDesc.of("a.Kind"), "ONE"),
                AnnotationValue.ofClass(ClassDesc.of("a.Value")),
                AnnotationValue.ofAnnotation(ClassAnnotation.of(ClassDesc.of("a.Inner"))),
                AnnotationValue.ofArray(AnnotationValue.ofBoolean(true), AnnotationValue.ofChar('c'))
            )
        val elements = values.mapIndexed { index, value -> AnnotationElement.of("v$index", value) }
        val bytes =
            bytes("a.T") { builder ->
                builder.withMethod("x", noArguments, ClassFile.ACC_PUBLIC) { method ->
                    method.with(
                        RuntimeVisibleAnnotationsAttribute.of(
                            ClassAnnotation.of(ClassDesc.of("a.Values"), elements),
                            ClassAnnotation.of(ClassDesc.of("org.junit.jupiter.api.Test"))
                        )
                    )
                    method.withCode { it.return_() }
                }
            }

        assertThat(ClassIndex.read(bytes)?.test).isTrue()
    }

    @Test
    fun `refuses bytes that are no class file`() {
        val bytes = bytes("a.B")
        val wrongMagic = bytes.copyOf().also { it[0] = 0 }
        val unknownConstant = bytes.copyOf().also { it[FIRST_CONSTANT_TAG] = UNUSED_TAG }

        assertThatThrownBy { ClassIndex.read(wrongMagic) }.isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { ClassIndex.read(unknownConstant) }.isInstanceOf(IllegalArgumentException::class.java)
    }

    private fun isClass(path: Path): Boolean = path.fileName.toString().endsWith(".class")

    private fun oracle(bytes: ByteArray): CompiledClass? {
        val model = ClassFile.of().parse(bytes)
        val internalName = model.thisClass().asInternalName()
        if (internalName.substringAfterLast('/').endsWith("-info")) return null
        val directory = internalName.substringBeforeLast('/', "")
        val source =
            model.findAttribute(Attributes.sourceFile()).map {
                listOf(directory, it.sourceFile().stringValue()).filter(String::isNotEmpty).joinToString("/")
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
            supertypes.map { it.asInternalName().replace('/', '.') },
            references - name,
            bytes.size
        )
    }

    private fun referenced(entry: ClassEntry): String? {
        val name = entry.asInternalName().trimStart('[')
        return when {
            name == entry.asInternalName() -> name.replace('/', '.')
            name.startsWith('L') && name.endsWith(';') -> name.substring(1, name.length - 1).replace('/', '.')
            else -> null
        }
    }

    private fun test(model: ClassModel): Boolean =
        model.methods().any { method ->
            method
                .findAttribute(Attributes.runtimeVisibleAnnotations())
                .map { attribute ->
                    attribute.annotations().any { it.className().stringValue().startsWith("Lorg/junit/") }
                }.orElse(false)
        }

    private fun shared(model: ClassModel): Boolean {
        val visible = { flags: AccessFlags ->
            !flags.has(AccessFlag.PRIVATE) && !flags.has(AccessFlag.SYNTHETIC)
        }
        return model.flags().has(AccessFlag.PUBLIC) &&
            (
                model.methods().any { visible(it.flags()) && it.methodName().stringValue() != "<clinit>" } ||
                    model.fields().any { visible(it.flags()) }
            )
    }
}

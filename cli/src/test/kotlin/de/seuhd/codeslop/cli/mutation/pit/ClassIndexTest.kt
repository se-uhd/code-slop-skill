package de.seuhd.codeslop.cli.mutation.pit

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.lang.classfile.ClassBuilder
import java.lang.classfile.ClassFile
import java.lang.classfile.attribute.ModuleAttribute
import java.lang.classfile.attribute.RuntimeVisibleAnnotationsAttribute
import java.lang.classfile.attribute.SourceFileAttribute
import java.lang.constant.ClassDesc
import java.lang.constant.ConstantDescs
import java.lang.constant.MethodTypeDesc
import java.lang.constant.ModuleDesc
import java.lang.reflect.AccessFlag
import java.nio.file.Files
import java.nio.file.Path
import java.lang.classfile.Annotation as ClassAnnotation

class ClassIndexTest {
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
        val nested = ClassIndex.read(bytes("a.b.Outer\$Inner", source = "Outer.kt"))
        val unnamed = ClassIndex.read(bytes("Top", source = "Top.kt"))

        assertThat(nested).isEqualTo(CompiledClass("a.b.Outer\$Inner", "a/b/Outer.kt", test = false, shared = false))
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
                method(it, "access\$helper", public or ClassFile.ACC_STATIC or ClassFile.ACC_SYNTHETIC)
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
        Files.write(classes.resolve("B\$C.class"), bytes("a.B\$C"))
        val module = ModuleAttribute.of(ModuleDesc.of("probe")) { it.moduleFlags(AccessFlag.OPEN) }
        Files.write(work.resolve("classes/module-info.class"), ClassFile.of().buildModule(module))
        Files.writeString(classes.resolve("notes.txt"), "no class")

        val index = ClassIndex.read(listOf(work.resolve("classes"), work.resolve("missing")))

        assertThat(index.ofSource("a/B.kt").map { it.name }).containsExactlyInAnyOrder("a.B", "a.B\$C")
        assertThat(index.ofSource("a/C.kt")).isEmpty()
        assertThat(index.hasTopLevel("a.B")).isTrue()
        assertThat(index.hasTopLevel("a.C")).isFalse()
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
    }
}

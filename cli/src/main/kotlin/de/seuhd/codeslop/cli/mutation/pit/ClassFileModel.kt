package de.seuhd.codeslop.cli.mutation.pit

import java.io.ByteArrayInputStream
import java.io.DataInputStream

// External: https://docs.oracle.com/javase/specs/jvms/se17/html/jvms-4.html the class file structures that ClassIndex
// reads, parsed with the Java 17 API only (ADR 001)
internal class ClassFileModel(
    val access: Int,
    val name: String,
    val superclass: String?,
    val interfaces: List<String>,
    val classEntries: List<String>,
    val sourceFile: String?,
    val fields: List<Member>,
    val methods: List<Member>
) {
    class Member(
        val access: Int,
        val name: String,
        val annotations: List<String>
    )

    companion object {
        const val PUBLIC = 0x0001
        const val PRIVATE = 0x0002
        const val SYNTHETIC = 0x1000
        private const val MAGIC = 0xCAFEBABE.toInt()

        fun parse(bytes: ByteArray): ClassFileModel {
            val input = DataInputStream(ByteArrayInputStream(bytes))
            require(input.readInt() == MAGIC) { "The bytes are not a class file." }
            input.skipNBytes(VERSION_BYTES)
            val pool = ConstantPool.read(input)
            val access = input.readUnsignedShort()
            val name = pool.className(input.readUnsignedShort())
            val superclass = input.readUnsignedShort().takeIf { it != 0 }?.let(pool::className)
            val interfaces = List(input.readUnsignedShort()) { pool.className(input.readUnsignedShort()) }
            val fields = List(input.readUnsignedShort()) { member(input, pool) }
            val methods = List(input.readUnsignedShort()) { member(input, pool) }
            var sourceFile: String? = null
            repeat(input.readUnsignedShort()) {
                val attribute = pool.utf8(input.readUnsignedShort())
                val length = input.readInt()
                if (attribute == SOURCE_FILE) {
                    sourceFile = pool.utf8(input.readUnsignedShort())
                } else {
                    input.skipNBytes(length.toLong())
                }
            }
            return ClassFileModel(access, name, superclass, interfaces, pool.classNames(), sourceFile, fields, methods)
        }

        private fun member(
            input: DataInputStream,
            pool: ConstantPool
        ): Member {
            val access = input.readUnsignedShort()
            val name = pool.utf8(input.readUnsignedShort())
            input.readUnsignedShort()
            val annotations = mutableListOf<String>()
            repeat(input.readUnsignedShort()) {
                val attribute = pool.utf8(input.readUnsignedShort())
                val length = input.readInt()
                if (attribute == ANNOTATIONS) {
                    repeat(input.readUnsignedShort()) { annotations += annotation(input, pool) }
                } else {
                    input.skipNBytes(length.toLong())
                }
            }
            return Member(access, name, annotations)
        }

        private fun annotation(
            input: DataInputStream,
            pool: ConstantPool
        ): String {
            val type = pool.utf8(input.readUnsignedShort())
            repeat(input.readUnsignedShort()) {
                input.readUnsignedShort()
                elementValue(input, pool)
            }
            return type
        }

        private fun elementValue(
            input: DataInputStream,
            pool: ConstantPool
        ) {
            when (val tag = input.readUnsignedByte().toChar()) {
                in CONSTANT_TAGS, 'c' -> input.readUnsignedShort()
                'e' -> input.skipNBytes(ENUM_BYTES)
                '@' -> annotation(input, pool)
                '[' -> repeat(input.readUnsignedShort()) { elementValue(input, pool) }
                else -> throw IllegalArgumentException("The element value has the unknown tag $tag.")
            }
        }

        private const val VERSION_BYTES = 4L
        private const val ENUM_BYTES = 4L
        private const val SOURCE_FILE = "SourceFile"
        private const val ANNOTATIONS = "RuntimeVisibleAnnotations"
        private const val CONSTANT_TAGS = "BCDFIJSZs"
    }
}

private class ConstantPool(
    private val utf8: Map<Int, String>,
    private val classes: Map<Int, Int>
) {
    fun utf8(index: Int): String = utf8.getValue(index)

    fun className(index: Int): String = utf8(classes.getValue(index))

    fun classNames(): List<String> = classes.keys.sorted().map(::className)

    companion object {
        private const val UTF8 = 1
        private const val INTEGER = 3
        private const val FLOAT = 4
        private const val LONG = 5
        private const val DOUBLE = 6
        private const val CLASS = 7
        private const val STRING = 8
        private const val METHOD_HANDLE = 15
        private const val METHOD_TYPE = 16
        private const val MODULE = 19
        private const val PACKAGE = 20
        private const val METHOD_HANDLE_BYTES = 3L

        private val TWO_INDEXES = setOf(9, 10, 11, 12, 17, 18)

        fun read(input: DataInputStream): ConstantPool {
            val utf8 = mutableMapOf<Int, String>()
            val classes = mutableMapOf<Int, Int>()
            val count = input.readUnsignedShort()
            var index = 1
            while (index < count) {
                val tag = input.readUnsignedByte()
                when (tag) {
                    UTF8 -> utf8[index] = input.readUTF()
                    CLASS -> classes[index] = input.readUnsignedShort()
                    STRING, METHOD_TYPE, MODULE, PACKAGE -> input.readUnsignedShort()
                    INTEGER, FLOAT -> input.readInt()
                    LONG, DOUBLE -> input.readLong()
                    METHOD_HANDLE -> input.skipNBytes(METHOD_HANDLE_BYTES)
                    in TWO_INDEXES -> input.readInt()
                    else -> throw IllegalArgumentException("The constant $index has the unknown tag $tag.")
                }
                // External: https://docs.oracle.com/javase/specs/jvms/se17/html/jvms-4.html#jvms-4.4.5 a long or a
                // double takes two entries in the constant pool
                index += if (tag == LONG || tag == DOUBLE) 2 else 1
            }
            return ConstantPool(utf8, classes)
        }
    }
}

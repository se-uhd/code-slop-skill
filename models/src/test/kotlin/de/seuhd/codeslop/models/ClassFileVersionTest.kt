package de.seuhd.codeslop.models

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.Path

/** Checks the class file version of the jar, which a repository loads into its own JVM, such as Java 17 or 21. */
class ClassFileVersionTest {
    @Test
    fun `compiles every class of the jar for Java 17`() {
        val classes =
            Path.of(
                Arguments::class.java.protectionDomain.codeSource.location
                    .toURI()
            )
        val versions =
            Files.walk(classes).use { files ->
                files
                    .filter { it.toString().endsWith(".class") }
                    .map { ByteBuffer.wrap(Files.readAllBytes(it)).getShort(MAJOR_OFFSET).toInt() }
                    .toList()
            }

        assertThat(versions).isNotEmpty().allMatch { it == JAVA_17 }
    }

    private companion object {
        const val MAJOR_OFFSET = 6
        const val JAVA_17 = 61
    }
}

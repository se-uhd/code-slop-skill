package de.seuhd.codeslop.cli

import de.seuhd.codeslop.cli.check.CheckResult
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.Path

/** The class files in the jar, which a repository loads into its own JVM, such as one with Java 25. */
class ClassFileVersionTest {
    @Test
    fun `compiles every class of the jar for Java 25`() {
        val classes =
            Path.of(
                CheckResult::class.java.protectionDomain.codeSource.location
                    .toURI()
            )
        val versions =
            Files.walk(classes).use { files ->
                files
                    .filter { it.toString().endsWith(".class") }
                    .map { ByteBuffer.wrap(Files.readAllBytes(it)).getShort(MAJOR_OFFSET).toInt() }
                    .toList()
            }

        assertThat(versions).isNotEmpty().allMatch { it == JAVA_25 }
    }

    private companion object {
        const val MAJOR_OFFSET = 6
        const val JAVA_25 = 69
    }
}

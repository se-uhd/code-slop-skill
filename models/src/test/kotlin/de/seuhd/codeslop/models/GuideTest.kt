package de.seuhd.codeslop.models

import org.assertj.core.api.Assertions.assertThat
import org.jetbrains.kotlin.cli.common.ExitCode
import org.jetbrains.kotlin.cli.jvm.K2JVMCompiler
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.readText
import kotlin.io.path.writeText

/**
 * Compiles the Kotlin examples in docs/models/jvm.md against the library. The examples in one section share a package,
 * and the resource `guide/<section>.kt` declares the application code that they use.
 */
class GuideTest {
    @Test
    fun `each Kotlin example of the guide compiles against the library`(
        @TempDir dir: Path
    ) {
        val sections = kotlinExamples(Path.of(System.getProperty("guide")).readText())
        val sources = dir.resolve("src").createDirectories()
        val files =
            sections.flatMap { (section, examples) ->
                val header = "package $PACKAGE.$section\n\n${IMPORTS.joinToString("\n") { "import $it" }}\n\n"
                val app = javaClass.getResource("/guide/$section.kt")?.readText()
                examples.mapIndexed { index, example ->
                    sources.resolve("${section}_$index.kt").also { it.writeText(header + example) }
                } + listOfNotNull(app?.let { text -> sources.resolve("${section}_app.kt").also { it.writeText(text) } })
            }
        val messages = ByteArrayOutputStream()
        val options = listOf("-no-stdlib", "-no-reflect", "-jvm-target", JVM_TARGET, "-d", "${dir.resolve("classes")}")
        val classpath = listOf("-classpath", System.getProperty("java.class.path"))

        val exit =
            K2JVMCompiler().exec(
                PrintStream(messages, true, Charsets.UTF_8),
                *buildList {
                    addAll(options)
                    addAll(classpath)
                    addAll(files.map { "$it" })
                }.toTypedArray()
            )

        assertThat(sections.keys).contains("map_each_action_to_a_function", "replay_the_steps_of_a_model")
        assertThat(exit).describedAs(messages.toString(Charsets.UTF_8)).isEqualTo(ExitCode.OK)
    }

    private fun kotlinExamples(guide: String): Map<String, List<String>> {
        val sections = linkedMapOf<String, MutableList<String>>()
        var section = "introduction"
        var example: StringBuilder? = null
        for (line in guide.lines()) {
            when {
                example == null && line.startsWith("## ") -> {
                    section = slug(line.removePrefix("## "))
                }

                example == null && line == "```kotlin" -> {
                    example = StringBuilder()
                }

                example != null && line == "```" -> {
                    sections.getOrPut(section) { mutableListOf() } += example.toString()
                    example = null
                }

                example != null -> {
                    example.appendLine(line)
                }
            }
        }
        return sections
    }

    private fun slug(heading: String): String = heading.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_')

    private companion object {
        const val PACKAGE = "de.seuhd.codeslop.models.guide"
        const val JVM_TARGET = "25"
        val IMPORTS =
            listOf(
                "de.seuhd.codeslop.models.alloy.*",
                "de.seuhd.codeslop.models.statechart.*",
                "org.assertj.core.api.Assertions.assertThat",
                "org.junit.jupiter.api.DynamicTest",
                "org.junit.jupiter.api.DynamicTest.dynamicTest",
                "org.junit.jupiter.api.Test",
                "org.junit.jupiter.api.TestFactory",
                "java.nio.file.Path",
                "java.util.UUID",
                "kotlin.io.path.readText",
                "kotlin.reflect.KClass",
                "kotlin.reflect.full.isSubclassOf"
            )
    }
}

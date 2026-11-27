package de.seuhd.codeslop

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.UntrackedTask
import org.gradle.process.ExecOperations
import java.io.ByteArrayOutputStream
import javax.inject.Inject
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Checks the mutants of the source files that changed since [base] against the thresholds of PIT, after an
 * incremental run (ADR 011): the score over all their mutants and the test strength over the covered ones.
 */
@UntrackedTask(because = "it reads the history of Git")
abstract class PitestChanged
    @Inject
    constructor(
        private val exec: ExecOperations
    ) : DefaultTask() {
        /** The revision that the change starts from, such as the base of a pull request. */
        @get:Input
        abstract val base: Property<String>

        @get:InputFile
        @get:PathSensitive(PathSensitivity.NONE)
        abstract val mutations: RegularFileProperty

        @get:Internal
        abstract val sources: DirectoryProperty

        @get:Input
        abstract val mutationThreshold: Property<Int>

        @get:Input
        abstract val testStrengthThreshold: Property<Int>

        @TaskAction
        fun check() {
            val root = sources.get().asFile
            val changed = changedSources(root.path)
            val mutants = mutants().filter { (pkg, file, _) -> "$pkg/$file" in changed }
            val total = mutants.size
            val covered = mutants.count { it.third != "NO_COVERAGE" }
            val killed = mutants.count { it.third in KILLED }
            if (total == 0) {
                logger.lifecycle("PIT: the change touches no mutant of ${changed.size} changed source files.")
                return
            }
            val score = PERCENT * killed / total
            val strength = if (covered == 0) PERCENT else PERCENT * killed / covered
            logger.lifecycle(
                "PIT on the changed files: $total mutants, $killed killed ($score%), test strength $strength%."
            )
            val failures =
                listOfNotNull(
                    "the mutation score $score% is below ${mutationThreshold.get()}%"
                        .takeIf { score < mutationThreshold.get() },
                    "the test strength $strength% is below ${testStrengthThreshold.get()}%"
                        .takeIf { strength < testStrengthThreshold.get() }
                )
            if (failures.isNotEmpty()) {
                throw GradleException("PIT on the files that changed since ${base.get()}: ${failures.joinToString()}.")
            }
        }

        private fun changedSources(root: String): Set<String> {
            val out = ByteArrayOutputStream()
            exec.exec {
                commandLine("git", "diff", "--name-only", "--relative", "${base.get()}...HEAD", "--", ".")
                workingDir(root)
                standardOutput = out
            }
            return out
                .toString()
                .lines()
                .filter { it.isNotBlank() }
                .toSet()
        }

        private fun mutants(): List<Triple<String, String, String>> {
            val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(mutations.get().asFile)
            val nodes = document.getElementsByTagName("mutation")
            return (0 until nodes.length).map { index ->
                val node = nodes.item(index) as org.w3c.dom.Element
                val type = node.getElementsByTagName("mutatedClass").item(0).textContent
                val file = node.getElementsByTagName("sourceFile").item(0).textContent
                Triple(type.substringBeforeLast('.').replace('.', '/'), file, node.getAttribute("status"))
            }
        }

        private companion object {
            const val PERCENT = 100
            val KILLED = setOf("KILLED", "TIMED_OUT", "MEMORY_ERROR", "RUN_ERROR")
        }
    }

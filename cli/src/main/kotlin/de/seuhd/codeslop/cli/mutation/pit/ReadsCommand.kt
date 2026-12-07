package de.seuhd.codeslop.cli.mutation.pit

import de.seuhd.codeslop.cli.mutation.MutationMode
import de.seuhd.codeslop.cli.mutation.MutationModeException
import java.nio.file.Files
import java.nio.file.Path

/**
 * The modes of `mutation --tool pit` for the record of the reads (ADR 020). `--list-reads` prints the record
 * ([TestReads]) of the recordings of `testReads`, and `--list-tests` the test classes in a record that load a class of
 * the group.
 */
object ReadsCommand {
    /** The modes, which [TargetsCommand] adds to those of PIT. */
    val modes: List<MutationMode> = listOf(Reads, Tests)

    private object Reads : MutationMode {
        override val flag = "--list-reads"
        override val options = TargetsCommand.OPTIONS

        override fun run(request: MutationMode.Request) = listReads(request)
    }

    private object Tests : MutationMode {
        override val flag = "--list-tests"
        override val options = TargetsCommand.OPTIONS

        override fun run(request: MutationMode.Request) = listTests(request)
    }

    private fun listTests(request: MutationMode.Request) {
        val root = TargetsCommand.root(request)
        val record =
            request.report.takeIf { Files.isRegularFile(it) }?.let(TestReads::read)
                ?: throw MutationModeException("--list-tests reads a record of the reads, not ${request.report}")
        val include = TargetsCommand.list(request.values, "--include")
        val exclude = TargetsCommand.list(request.values, "--exclude")
        val group = PitTargets.mainClasses(root, TargetsCommand.project(request)).topLevelsIn(include, exclude)
        request.out.println(record.loaders(group).sorted().joinToString(","))
    }

    private fun listReads(request: MutationMode.Request) {
        val root = TargetsCommand.root(request)
        val project = TargetsCommand.project(request)
        val jvms = recordings(request.report).map(::jvm)
        val checkout = ReadsRecorder.checkout(root) ?: throw MutationModeException("Git lists no file of $root")
        ReadsRecorder(
            root,
            project,
            PitTargets.mainClasses(root, project),
            PitTargets.testClasses(root, project),
            checkout
        ).record(jvms)
            .lines
            .forEach(request.out::println)
    }

    private fun recordings(folder: Path): List<Path> =
        folder.takeIf { Files.isDirectory(it) }?.let { dir ->
            Files.list(dir).use { files -> files.filter { it.fileName.toString().endsWith(".jfr") }.toList() }.sorted()
        } ?: throw MutationModeException("--list-reads reads a folder of recordings of JFR, not $folder")

    private fun jvm(recording: Path): TestJvm =
        runCatching { ReadsRecorder.read(recording) }.getOrElse {
            throw MutationModeException("$recording is no recording of JFR that can be read: $it", it)
        }
}

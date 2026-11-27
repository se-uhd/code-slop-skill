package de.seuhd.codeslop.cli.checks.testing

import de.seuhd.codeslop.cli.check.Violation
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.name

/**
 * A fixture of the parity tests in `src/test/resources/parity/`, copied into a Git repository. A path segment
 * `dot-<name>` becomes `.<name>` and a file `<name>.in` becomes `<name>`, so that the resources hold no `.claude`
 * folder and no `CLAUDE.md` that an agent would load. The folder `expected-old` and the file `expected-old.txt` stay
 * out of the copy.
 */
object Fixture {
    fun copy(
        name: String,
        target: Path
    ): GitRepository {
        val source = Path.of(Fixture::class.java.getResource("/parity/$name")!!.toURI())
        Files.walk(source).use { paths ->
            paths
                .filter { Files.isRegularFile(it) && !source.relativize(it).toString().startsWith("expected-old") }
                .forEach { file ->
                    val relative =
                        source
                            .relativize(file)
                            .map { it.name.replace(Regex("^dot-"), ".").removeSuffix(".in") }
                            .joinToString("/")
                    Files.createDirectories(target.resolve(relative).parent)
                    Files.copy(file, target.resolve(relative))
                }
        }
        return GitRepository.init(target).also { it.git("add", "-A") }
    }

    /** A resource of the fixture [name], such as its `expected-old.txt`. */
    fun text(
        name: String,
        path: String
    ): String = Files.readString(Path.of(Fixture::class.java.getResource("/parity/$name/$path")!!.toURI()))

    /** The file and the line of each violation as `path:line`, or `path` for a violation of the whole file. */
    fun locations(violations: List<Violation>): List<String> =
        violations.map { if (it.line == null) it.path else "${it.path}:${it.line}" }.sorted()

    /** The file and the line of each line `path:line: message` or `path: message` that an old check printed. */
    fun locations(output: String): List<String> =
        output
            .lines()
            .filter { it.isNotBlank() }
            .map { line ->
                val match = LOCATED.find(line) ?: FILE.find(line)!!
                match.groupValues
                    .drop(1)
                    .filter { it.isNotEmpty() }
                    .joinToString(":")
            }.sorted()

    /**
     * [text] without the lines that set one of the [keys], such as `key = value` or `key: value`. A key with its value,
     * such as `lineLength: false`, leaves out only the lines with that value.
     */
    fun without(
        text: String,
        vararg keys: String
    ): String =
        text
            .lines()
            .filterNot { line -> keys.any { key -> sets(line.trim(), key) } }
            .joinToString("\n")

    private fun sets(
        line: String,
        key: String
    ): Boolean {
        val rest = line.removePrefix(key).trimStart()
        return line.startsWith(key) && (key.contains(':') || rest.startsWith(":") || rest.startsWith("="))
    }

    private val LOCATED = Regex("""^(.+?):(\d+): """)
    private val FILE = Regex("""^(.+?): """)
}

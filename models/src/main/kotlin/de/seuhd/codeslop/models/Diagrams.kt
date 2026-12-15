package de.seuhd.codeslop.models

import net.sourceforge.plantuml.FileFormat
import net.sourceforge.plantuml.FileFormatOption
import net.sourceforge.plantuml.SourceStringReader
import net.sourceforge.plantuml.error.PSystemError
import java.io.ByteArrayOutputStream
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.extension
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.readText
import kotlin.io.path.writeText

private val EMBEDDED_SOURCE = Regex("""<\?plantuml-src (\S+)\?>""")

/**
 * Renders the PlantUML source [source] as SVG.
 *
 * @param source a PlantUML diagram
 * @return the SVG document
 * @throws IllegalArgumentException if PlantUML cannot read the source, instead of an SVG that shows the error
 */
fun renderSvg(source: String): String {
    val reader = SourceStringReader(source)
    reader.blocks.map { it.diagram }.filterIsInstance<PSystemError>().firstOrNull()?.let { error ->
        val line = error.lineLocation?.position?.plus(1)
        throw IllegalArgumentException("PlantUML cannot read line $line of the diagram: ${error.firstError?.error}")
    }
    val out = ByteArrayOutputStream()
    reader.outputImage(out, FileFormatOption(FileFormat.SVG))
    return out.toString(Charsets.UTF_8)
}

/**
 * Returns whether [file] holds [content]. For an SVG, it compares only the PlantUML source that each SVG embeds,
 * because PlantUML measures text with the fonts of the platform, so one source gives a different SVG on each platform.
 *
 * @param file a committed diagram
 * @param content the PlantUML source or the SVG generated from the current model
 */
fun isCurrent(
    file: Path,
    content: String
): Boolean =
    when {
        !file.exists() -> false
        file.extension != "svg" -> file.readText() == content
        else -> embeddedSource(file.readText()) == checkNotNull(embeddedSource(content)) { "The SVG embeds no source." }
    }

/**
 * Writes the diagrams [files] in the mode `write`, or returns the diagrams that differ from [files] in the mode
 * `check`.
 *
 * @param mode `write` or `check`
 * @param directory the diagram directory
 * @param files the content of each diagram, by its path in [directory]
 * @return the paths of the diagrams that differ, or an empty list in the mode `write`
 */
fun writeOrCompare(
    mode: String,
    directory: Path,
    files: Map<Path, String>
): List<Path> {
    if (mode == "write") {
        directory.createDirectories()
        files.forEach { (file, content) -> file.writeText(content) }
        return emptyList()
    }
    return files.filterNot { (file, content) -> isCurrent(file, content) }.keys.toList()
}

/**
 * Returns each `.puml` or `.svg` file in [directory] that is not in [diagrams], such as the chart of a deleted model.
 *
 * @param directory the diagram directory
 * @param diagrams the paths of the diagrams that the current models give
 */
fun unknownDiagrams(
    directory: Path,
    diagrams: Collection<Path>
): List<Path> {
    if (!directory.isDirectory()) return emptyList()
    val known = diagrams.map { it.toAbsolutePath().normalize() }.toSet()
    return directory
        .listDirectoryEntries()
        .filter { it.isRegularFile() && it.extension in DIAGRAM_EXTENSIONS }
        .filterNot { it.toAbsolutePath().normalize() in known }
        .sorted()
}

private val DIAGRAM_EXTENSIONS = setOf("puml", "svg")

private fun embeddedSource(svg: String): String? = EMBEDDED_SOURCE.find(svg)?.groupValues?.get(1)

package de.seuhd.codeslop.cli.catalog

import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.io.path.isRegularFile
import kotlin.io.path.readText
import kotlin.io.path.walk

/**
 * The data files of the catalogs and profiles, under `rules/` and `profiles/`. The jar holds them under `code-slop/`,
 * and a check of the repository reads them from the root of the repository instead.
 */
class Resources(
    private val base: Path
) {
    /** The files under [directory], relative to it, such as `kotlin/junit5/profile.toml` under `profiles`. */
    fun list(directory: String): Map<String, String> {
        val dir = base.resolve(directory)
        if (!Files.isDirectory(dir)) return emptyMap()
        return dir
            .walk()
            .filter { it.isRegularFile() }
            .associate { dir.relativize(it).invariantSeparatorsPathString to it.readText() }
            .toSortedMap()
    }

    companion object {
        /** The data files of the running jar, or of the build directory when the classes are not in a jar. */
        fun bundled(): Resources {
            val location =
                Path.of(
                    Resources::class.java.protectionDomain.codeSource.location
                        .toURI()
                )
            val root =
                if (Files.isDirectory(location)) {
                    location.parent.parent.parent
                        .resolve("resources/main")
                } else {
                    FileSystems.newFileSystem(location).getPath("/")
                }
            return Resources(root.resolve("code-slop"))
        }

        fun repository(root: Path): Resources = Resources(root)
    }
}

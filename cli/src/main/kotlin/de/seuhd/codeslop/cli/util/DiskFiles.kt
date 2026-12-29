package de.seuhd.codeslop.cli.util

import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import kotlin.io.path.invariantSeparatorsPathString

/** The files on disk, for a folder outside a Git repository. */
object DiskFiles {
    /**
     * The files and the symbolic links below [folder], relative to [root] and sorted, without the folders that
     * [skipped] accepts by such a path. A folder that cannot be read throws an [IOException] with its path.
     */
    fun below(
        root: Path,
        folder: Path = root,
        skipped: (String) -> Boolean = { false }
    ): List<String> {
        val found = mutableListOf<String>()
        Files.walkFileTree(
            folder,
            object : SimpleFileVisitor<Path>() {
                override fun preVisitDirectory(
                    dir: Path,
                    attributes: BasicFileAttributes
                ): FileVisitResult =
                    if (dir != folder && skipped(relative(dir))) {
                        FileVisitResult.SKIP_SUBTREE
                    } else {
                        FileVisitResult.CONTINUE
                    }

                override fun visitFile(
                    file: Path,
                    attributes: BasicFileAttributes
                ): FileVisitResult {
                    found += relative(file)
                    return FileVisitResult.CONTINUE
                }

                override fun visitFileFailed(
                    file: Path,
                    failure: IOException
                ): FileVisitResult =
                    if (file != folder && skipped(relative(file))) FileVisitResult.CONTINUE else throw failure

                private fun relative(path: Path) = root.relativize(path).invariantSeparatorsPathString
            }
        )
        return found.sorted()
    }
}

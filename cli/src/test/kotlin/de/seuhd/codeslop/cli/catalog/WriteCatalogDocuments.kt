package de.seuhd.codeslop.cli.catalog

import de.seuhd.codeslop.cli.tests.Detectors
import java.nio.file.Files
import java.nio.file.Path

/** Writes `docs/catalog/` of the checkout at the first argument from its rules and profiles. */
fun main(args: Array<String>) {
    val root = Path.of(args.single())
    val resources = Resources.repository(root)
    CatalogDocs(Catalog.load(resources), Profile.load(resources), Detectors.all).render().forEach { (path, text) ->
        Files.createDirectories(root.resolve(path).parent)
        Files.writeString(root.resolve(path), text)
    }
}

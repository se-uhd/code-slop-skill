package de.seuhd.codeslop.cli.tests.detectors

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.invariantSeparatorsPathString

/** The detectors of a language use the helpers of `lang/` and `detectors/common/`, and no code of another language. */
class DetectorPackagesTest {
    private val detectors =
        // code-slop: allow testing-implementation-details the layers of ADR 004 limit the imports between the detector
        // packages
        Path.of(System.getProperty("user.dir"), "src/main/kotlin/de/seuhd/codeslop/cli/tests/detectors")

    @Test
    fun `no detector imports the detectors of another language`() {
        val files = Files.walk(detectors).use { paths -> paths.filter { it.toString().endsWith(".kt") }.toList() }
        val imports =
            files.flatMap { file ->
                val path = detectors.relativize(file).invariantSeparatorsPathString
                Files
                    .readAllLines(file)
                    .mapNotNull { IMPORT.find(it)?.groupValues?.get(1) }
                    .filter { it != path.substringBefore('/') && it != "common" }
                    .map { "$path imports detectors.$it" }
            }

        assertThat(files).isNotEmpty()
        assertThat(imports).isEmpty()
    }

    private companion object {
        val IMPORT = Regex("""^import de\.seuhd\.codeslop\.cli\.tests\.detectors\.(\w+)\.""")
    }
}

package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.tests.detectors.Detection
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/** A pattern detector reads the code outside the import statements, unless it reads the imports too. */
class PatternDetectorTest {
    @TempDir
    lateinit var root: Path

    private class Sleeps(
        inImports: Boolean
    ) : PatternDetector("fixed-sleep", Detector.ANY, """\bsleep\b""", "A sleep.", inImports = inImports)

    @Test
    fun `leaves out a match in an import statement unless the detector reads the imports`() {
        val text = "import { sleep } from './time.ts'\nawait sleep(10)\n"

        assertThat(Detection(root).lines(Sleeps(inImports = false), "a.test.ts", text)).containsExactly(2)
        assertThat(Detection(root).lines(Sleeps(inImports = true), "a.test.ts", text)).containsExactly(1, 2)
    }
}

package de.seuhd.codeslop.cli.tests.detectors.shell

import de.seuhd.codeslop.cli.tests.detectors.RepositoryScan
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/** The profile of Bats applies only to a file of Bats, not to every shell test file, such as one of shunit2. */
class BatsMarkersTest {
    @TempDir
    lateinit var root: Path

    private val scan by lazy { RepositoryScan(root) }

    @Test
    fun `gives a test of shunit2 no rule of Bats and keeps them for a file of Bats`() {
        val shunit =
            """
            #!/bin/sh
            testFiles() {
                [ -f a ] && [ -f b ]
                startSkipping
            }
            . shunit2
            """.trimIndent()
        val bats =
            """
            @test "finds the files" {
                [ -f a ] && [ -f b ]
                echo done
            }
            """.trimIndent()

        assertThat(scan.errors("ignored-check-status", "test/files_test.sh", shunit)).isEmpty()
        assertThat(scan.errors("ignored-check-status", "test/files.bats", bats)).containsExactly(2)
    }
}

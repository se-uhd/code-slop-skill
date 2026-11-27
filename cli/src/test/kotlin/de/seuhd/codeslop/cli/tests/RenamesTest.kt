package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.support.Repository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class RenamesTest {
    @TempDir
    lateinit var work: Path

    @Test
    fun `finds no renames outside a Git work tree`() {
        assertThat(Renames.since(work, "HEAD")).isEmpty()
    }

    @Test
    fun `reads the path of the baseline from the configuration of a revision, or the default path`() {
        val repository = Repository(work.resolve("repo"))
        repository.write(".code-slop.toml", "[tests]\nbaseline = \"ci/baseline.tsv\"\n")
        repository.commit()
        val configured = Renames.baselinePathAt(repository.root, "HEAD")
        repository.write(".code-slop.toml", "[tests]\nheuristics = \"report\"\n")
        repository.commit()

        assertThat(configured).isEqualTo("ci/baseline.tsv")
        assertThat(Renames.baselinePathAt(repository.root, "HEAD")).isEqualTo(Baseline.DEFAULT_PATH)
    }
}

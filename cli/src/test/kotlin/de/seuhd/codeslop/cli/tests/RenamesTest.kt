package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.support.Repository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class RenamesTest {
    @TempDir
    lateinit var work: Path

    @Test
    fun `does not find renames outside a Git work tree`() {
        assertThat(Renames.since(work, "HEAD")).isEmpty()
    }

    @Test
    fun `follows a committed link of the configuration to a file of the same commit`() {
        val repository = Repository(work.resolve("linked"))
        repository.write("config/shared.toml", "[tests]\nbaseline = \"config/baseline.tsv\"\n")
        Files.createSymbolicLink(repository.root.resolve("code-slop.toml"), Path.of("config/shared.toml"))
        repository.commit()

        assertThat(Renames.baselinePathAt(repository.root, "HEAD")).isEqualTo("config/baseline.tsv")
        assertThat(BaselineGuard(repository.root, Config.EMPTY).at("HEAD")?.path).isEqualTo("config/baseline.tsv")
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

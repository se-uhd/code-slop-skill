package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.support.Repository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.entry
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class RenamesTest {
    @TempDir
    lateinit var work: Path

    @Test
    fun `does not find renames outside a Git working tree`() {
        assertThat(Renames.since(work, "HEAD")).isEmpty()
    }

    @Test
    fun `follows a committed link of the configuration to a file of the same commit`() {
        val repository = Repository(work.resolve("linked"))
        repository.write("config/shared.toml", "[tests]\nbaseline = \"config/baseline.csv\"\n")
        Files.createSymbolicLink(repository.root.resolve("code-slop.toml"), Path.of("config/shared.toml"))
        repository.commit()

        assertThat(Renames.baselinePathAt(repository.root, "HEAD")).isEqualTo("config/baseline.csv")
        assertThat(BaselineGuard(repository.root, Config.EMPTY).at("HEAD")?.path).isEqualTo("config/baseline.csv")
    }

    @Test
    fun `reads the baseline at its path in a revision, and no TSV baseline beside a missing CSV baseline`() {
        val repository = Repository(work.resolve("tsv"))
        repository.write("ci/baseline.tsv", "rule\tpath\tcount\n")
        repository.write("ci/other.csv", "rule,path,count\n")
        repository.commit()

        val found =
            listOf("ci/baseline.csv", "ci/other.csv", "ci/missing.csv").map {
                Renames.baselineAt(repository.root, "HEAD", it)
            }

        assertThat(found).containsExactly(null, "rule,path,count\n", null)
    }

    @Test
    fun `finds the renames since the commit that changed a baseline whose name holds glob characters and a colon`() {
        val repository = Repository(work.resolve("glob"))
        repository.write(":b*?[ase].csv", "rule,path,count\n")
        repository.write("old.kt", "val a = 1\n")
        repository.commit()
        repository.git("mv", "old.kt", "new.kt")
        repository.commit()
        repository.write("bqqa.csv", "rule,path,count\n")
        repository.commit()

        assertThat(Renames.ofBaseline(repository.root, ":b*?[ase].csv")).containsExactly(entry("old.kt", "new.kt"))
    }

    @Test
    fun `reads the path of the baseline from the configuration of a revision, or the default path`() {
        val repository = Repository(work.resolve("repo"))
        repository.write(".code-slop.toml", "[tests]\nbaseline = \"ci/baseline.csv\"\n")
        repository.commit()
        val configured = Renames.baselinePathAt(repository.root, "HEAD")
        repository.write(".code-slop.toml", "[tests]\nheuristics = \"report\"\n")
        repository.commit()

        assertThat(configured).isEqualTo("ci/baseline.csv")
        assertThat(Renames.baselinePathAt(repository.root, "HEAD")).isEqualTo(Baseline.DEFAULT_PATH)
    }
}

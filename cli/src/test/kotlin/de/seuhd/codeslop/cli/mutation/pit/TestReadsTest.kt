package de.seuhd.codeslop.cli.mutation.pit

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class TestReadsTest {
    @TempDir
    lateinit var work: Path

    private val reads =
        TestReads(
            listOf(
                "a.RulesTest" to "plugins/code-slop/rules/writing.toml",
                "a.CatalogTest" to "plugins/code-slop/rules/tests.toml",
                "a.CatalogTest" to "docs/catalog/tests.md",
                "a.DesignTest" to "docs/design.md",
                "a.ConfigTest" to "mise.toml",
                "a.HookTest" to TestReads.PROCESS
            ),
            listOf("a.RulesTest" to "a.Rules", "a.CatalogTest" to "a.Rules", "a.CatalogTest" to "a.Catalog")
        )

    @Test
    fun `names the test classes that read a file and those that started a process`() {
        assertThat(reads.readers("docs/catalog/tests.md")).containsExactly("a.CatalogTest")
        assertThat(reads.readers("docs/adr/001.md")).isEmpty()
        assertThat(reads.readers(TestReads.PROCESS)).isEmpty()
        assertThat(reads.processes).containsExactly("a.HookTest")
    }

    @Test
    fun `names the test classes that loaded a class and the classes that a test class loaded`() {
        assertThat(reads.loaders(listOf("a.Rules"))).containsExactlyInAnyOrder("a.RulesTest", "a.CatalogTest")
        assertThat(reads.loaders(listOf("a.Catalog", "a.Gone"))).containsExactly("a.CatalogTest")
        assertThat(reads.loaders(emptyList())).isEmpty()
        assertThat(reads.loaded).containsExactlyInAnyOrder("a.Rules", "a.Catalog")
    }

    @Test
    fun `finds the readers of the nearest folder with a read, up to the root`() {
        assertThat(reads.nearest("plugins/code-slop/rules/new.toml"))
            .containsExactlyInAnyOrder("a.RulesTest", "a.CatalogTest")
        assertThat(reads.nearest("plugins/code-slop/skills/new/SKILL.md"))
            .containsExactlyInAnyOrder("a.RulesTest", "a.CatalogTest")
        assertThat(reads.nearest("docs/catalog/new/x.md")).containsExactly("a.CatalogTest")
        assertThat(reads.nearest("new/file.txt"))
            .containsExactlyInAnyOrder("a.RulesTest", "a.CatalogTest", "a.DesignTest", "a.ConfigTest")
        assertThat(reads.nearest("NEW.md")).hasSize(4)
        assertThat(TestReads(listOf("a.HookTest" to TestReads.PROCESS)).nearest("docs/x.md")).isEmpty()
    }

    @Test
    fun `writes and reads the record as lines of a test class, a kind, and a path or a class`() {
        val file = work.resolve("cli.reads")
        Files.write(file, reads.lines + "a.T\tdocs/x.md" + "a.T\twrite\tdocs/x.md" + "")

        val read = TestReads.read(file)

        assertThat(reads.lines)
            .hasSize(9)
            .isSorted
            .contains("a.HookTest\tread\t*", "a.DesignTest\tread\tdocs/design.md", "a.CatalogTest\tload\ta.Catalog")
        assertThat(read.lines).isEqualTo(reads.lines)
        assertThat(read.readers("mise.toml")).containsExactly("a.ConfigTest")
        assertThat(read.loaders(listOf("a.Catalog"))).containsExactly("a.CatalogTest")
        assertThat(TestReads(listOf("a.T" to "x", "a.T" to "x")).lines).containsExactly("a.T\tread\tx")
    }
}

package de.seuhd.codeslop.cli.catalog

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.StringForm
import de.seuhd.codeslop.cli.lang.Syntax
import de.seuhd.codeslop.cli.mutation.MutationAdapter
import de.seuhd.codeslop.cli.mutation.MutationReport
import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.tests.PatternDetector
import de.seuhd.codeslop.cli.tests.Weakening
import de.seuhd.codeslop.cli.util.GitTree
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

/**
 * A language, a profile, a detector, and a mutation adapter that exist only in this test pass the check of the rule
 * sets and the example test. `workaround` counts the syntax of the profile in a change. Adding them does not require a
 * change to other code.
 */
class ExtensionTest {
    @TempDir
    lateinit var work: Path

    private class Rust : LanguageAdapter {
        override val id = "rust"
        override val names = listOf("Rust", "cargo test")
        override val extensions = setOf("rs")
        override val testPatterns = listOf(Regex("(^|/)tests/"))
        override val exampleTestPath = "tests/example.rs"
        override val syntax =
            Syntax.CLike(listOf("//"), "/*" to "*/", nestedBlockComments = true, strings = listOf(StringForm("\"")))
    }

    private class CargoIgnoreWithoutReason :
        PatternDetector(
            "neverfail-test",
            "rust/cargo",
            """#\[ignore\]""",
            "A skip without a reason. Pass the reason."
        )

    private class CargoMutants : MutationAdapter {
        override val tool = "cargo-mutants"

        override fun parse(report: Path) = MutationReport(tool, emptyList(), emptyList())
    }

    private fun write(
        path: String,
        text: String
    ) {
        Files.createDirectories(work.resolve("plugin/$path").parent)
        Files.writeString(work.resolve("plugin/$path"), text)
    }

    @Test
    fun `accepts a new language, profile, detector, and mutation adapter`() {
        write(
            "rules/tests.toml",
            "[[rule]]\nid = \"neverfail-test\"\ntitle = \"A skip\"\ndetection = \"deterministic\"\n"
        )
        write(
            "profiles/rust/cargo/profile.toml",
            "[[rule]]\nid = \"neverfail-test\"\nbad = '''\n#[ignore]\nfn total() {}\n'''\n" +
                "good = '''\n#[ignore = \"needs the price service\"]\nfn total() {}\n'''\n"
        )
        write("mutation/cargo-mutants/README.md", "# cargo-mutants\n")
        val resources = Resources(work.resolve("plugin"))
        val profiles = Profile.load(resources)
        val detector = CargoIgnoreWithoutReason()
        val languages = Languages.all + Rust()
        val documents = CatalogDocs(Catalog.load(resources), profiles, listOf(detector)).render()

        val issues =
            CatalogCheck(resources, listOf(detector), listOf(CargoMutants()), languages).check(documents).issues
        val example = Example.of(listOf(detector), profiles).single()
        val scan = ExampleScan(profiles, languages, Catalog.load(resources))

        assertThat(issues).isEmpty()
        assertThat(scan.lines(work.resolve("bad"), example, "bad")).containsExactly(1)
        assertThat(scan.lines(work.resolve("good"), example, "good")).isEmpty()
    }

    @Test
    fun `counts the skips of a new framework in a change by the diff of its profile`() {
        write(
            "rules/tests.toml",
            "[[rule]]\nid = \"neverfail-test\"\ntitle = \"A weakened test\"\ndetection = \"deterministic\"\n" +
                "checked-by = [\"diff\"]\n"
        )
        write("profiles/rust/cargo/profile.toml", "[diff]\nskips = ['#\\[ignore\\b']\n")
        val resources = Resources(work.resolve("plugin"))
        val profiles = Profile.load(resources)
        val languages = Languages.all + Rust()
        val documents = CatalogDocs(Catalog.load(resources), profiles, emptyList()).render()
        val repository = Repository(work.resolve("repository"))
        repository.write("tests/order.rs", "#[test]\nfn total() {}\n")
        repository.commit()
        repository.write("tests/order.rs", "#[test]\n#[ignore]\nfn total() {}\n")

        val issues = CatalogCheck(resources, emptyList(), emptyList(), languages).check(documents).issues
        val weakened =
            Weakening(repository.root, Config.EMPTY, GitTree(repository.root, "HEAD"), profiles, languages)
                .issues(listOf("tests/order.rs"))

        assertThat(issues).isEmpty()
        assertThat(weakened.map { it.path to it.kind }).containsExactly("tests/order.rs" to "more-skipped-tests")
    }
}

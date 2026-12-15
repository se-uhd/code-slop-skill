package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.catalog.Profile
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.support.Repository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class ScanContextTest {
    @TempDir
    lateinit var work: Path

    private fun context(files: List<String>? = null) =
        ScanContext(work.toRealPath(), Config.EMPTY, TestFiles(work.toRealPath(), Config.EMPTY), Profile.bundled, files)

    private fun write(
        path: String,
        text: String
    ) {
        Files.createDirectories(work.resolve(path).parent)
        Files.writeString(work.resolve(path), text)
    }

    private fun source(
        path: String,
        text: String
    ) = SourceFile(path, Languages.of(path) { text }!!, text)

    @Test
    fun `lists the tracked and new files of the repository but not the ignored ones`() {
        val repository = Repository(work)
        repository.write(".gitignore", "ignored/\n")
        repository.write("tracked.kt", "val a = 1\n")
        repository.commit()
        repository.write("new.kt", "val b = 2\n")
        repository.write("ignored/old.kt", "val c = 3\n")

        val context = context()

        assertThat(context.repositoryFiles).containsExactlyInAnyOrder(".gitignore", "tracked.kt", "new.kt")
        assertThat(context.fromDisk).isFalse()
    }

    @Test
    fun `lists the files on disk outside a repository, without the generated directories`() {
        write("a.kt", "val a = 1\n")
        write("src/b.kt", "val b = 2\n")
        write("build/c.kt", "val c = 3\n")
        write("web/node_modules/lib/d.js", "var d = 4\n")
        val context = context()

        assertThat(context.repositoryFiles).containsExactly("a.kt", "src/b.kt")
        assertThat(context.fromDisk).isTrue()
    }

    @Test
    fun `reads a file up to two million bytes`() {
        write("limit.txt", "a".repeat(2_000_000))
        write("large.txt", "a".repeat(2_000_001))
        write("dir/a.txt", "a")

        assertThat(context().read("limit.txt")).hasSize(2_000_000)
        assertThat(context().read("large.txt")).isNull()
        assertThat(context().read("dir")).isNull()
        assertThat(context().read("missing.txt")).isNull()
    }

    @Test
    fun `does not read a file with a symbolic link on its path, inside or out of the root`() {
        val root = Files.createDirectories(work.resolve("repo")).toRealPath()
        write("repo/lib/checks.sh", "inside\n")
        write("outside/checks.sh", "outside\n")
        Files.createDirectories(root.resolve("tests"))
        Files.createSymbolicLink(root.resolve("tests/inside.bash"), Path.of("../lib/checks.sh"))
        Files.createSymbolicLink(root.resolve("tests/outside.bash"), Path.of("../../outside/checks.sh"))
        Files.createSymbolicLink(root.resolve("shared"), work.resolve("outside"))
        val context = ScanContext(root, Config.EMPTY, TestFiles(root, Config.EMPTY), Profile.bundled)

        assertThat(context.read("lib/checks.sh")).isEqualTo("inside\n")
        assertThat(listOf("tests/inside.bash", "tests/outside.bash", "shared/checks.sh").map(context::read))
            .containsOnlyNulls()
        assertThat(listOf("lib/checks.sh", "shared/checks.sh").map(context::link)).containsExactly(false, true)
    }

    @Test
    fun `reads a byte that is no UTF-8 as the replacement character and recognizes a link and a missing file`() {
        Files.write(work.resolve("latin1.txt"), byteArrayOf('G'.code.toByte(), 0xfc.toByte(), 'n'.code.toByte()))
        write("a.txt", "a")
        Files.createSymbolicLink(work.resolve("link.txt"), work.resolve("a.txt"))
        Files.createSymbolicLink(work.resolve("loose.txt"), work.resolve("gone.txt"))

        assertThat(context().read("latin1.txt")).isEqualTo("G\uFFFDn")
        assertThat(listOf("a.txt", "link.txt", "loose.txt", "gone.txt").map { context().link(it) })
            .containsExactly(false, true, true, false)
        assertThat(listOf("a.txt", "link.txt", "loose.txt", "gone.txt").map { context().exists(it) })
            .containsExactly(true, true, true, false)
    }

    @Test
    fun `collects the production files of a language and the phrases of their literals`() {
        write("src/main/kotlin/Cart.kt", $$"val text = \"The cart holds $n items\"\nval word = \"total\"\n")
        write("src/test/kotlin/CartTest.kt", "val text = \"the test file\"\n")
        write("src/cart.ts", "const text = 'a typescript text'\n")
        val files = listOf("src/main/kotlin/Cart.kt", "src/test/kotlin/CartTest.kt", "src/cart.ts", "src/Gone.kt")
        val context = context(files)

        assertThat(context.production("kotlin").map { it.path }).containsExactly("src/main/kotlin/Cart.kt")
        assertThat(context.production("typescript").map { it.path }).containsExactly("src/cart.ts")
        assertThat(context.production("cobol")).isEmpty()
        assertThat(
            context.productionPhrases("kotlin").map {
                it.text
            }
        ).containsExactlyInAnyOrder("The cart holds", "items", "total")
    }

    @Test
    fun `reads the values of the data files that a production file of the language names as its phrases`() {
        write("mac/agent.sh", $$"PRODUCTS_FILE=\"$REPO_DIR/mac/products.tsv\"\nFEED=\"tests/fixtures/feed.json\"\n")
        write("mac/products.tsv", "postgres\t--version\tthe server of %s\n")
        write("tests/fixtures/feed.json", "[\"a fixture of the tests\"]\n")
        write("docs/unused.json", "[\"a file that no code reads\"]\n")
        write("src/cart.ts", "const text = 'a typescript text'\n")
        val files = listOf("mac/agent.sh", "mac/products.tsv", "tests/fixtures/feed.json", "docs/unused.json")
        val context = context(files + "src/cart.ts")

        assertThat(context.data.of(context.production("shell"))).containsExactly("mac/products.tsv")
        assertThat(context.data.of(context.production("typescript"))).isEmpty()
        assertThat(context.productionPhrases("shell")).contains(
            Phrase("postgres"),
            Phrase("--version"),
            Phrase("the server of", after = true)
        )
        assertThat(context.productionPhrases("typescript").map { it.text }).containsExactly("a typescript text")
    }

    @Test
    fun `reads the values of the data files of tests data as the phrases of every language`() {
        write("docs/messages.json", "{\"sent\": \"The message is on its way\"}\n")
        write("docs/notes.txt", "a note\n")
        val files = listOf("docs/messages.json", "docs/notes.txt")
        val config = Config(mapOf("tests" to mapOf("data" to listOf("docs/*.json"))))
        val context = ScanContext(work, config, TestFiles(work, config), emptyList(), files)

        assertThat(context.productionPhrases("kotlin")).containsExactly(Phrase("The message is on its way"))
        assertThat(context.productionPhrases("go")).containsExactly(Phrase("The message is on its way"))
    }

    @Test
    fun `adds the phrases of the modules of jq to those of the shell, whose tests run them, only`() {
        write("lib/report.jq", "def missing: \"the report has no section of services\";\n")
        write("lib/report.sh", "echo 'the report reached the server'\n")
        write("src/Report.kt", "val text = \"the report reached the client\"\n")
        val context = context(listOf("lib/report.jq", "lib/report.sh", "src/Report.kt"))

        assertThat(context.productionPhrases("shell").map { it.text })
            .containsExactlyInAnyOrder("the report reached the server", "the report has no section of services")
        assertThat(context.productionPhrases("kotlin").map { it.text }).containsExactly("the report reached the client")
        assertThat(context.productionPhrases("jq").map { it.text })
            .containsExactly("the report has no section of services")
    }

    @Test
    fun `applies a profile by a marker in the file, without markers, or by a build file`() {
        val junit = source("src/test/kotlin/ATest.kt", "import org.junit.jupiter.api.Test\n")
        val plain = source("src/test/kotlin/BTest.kt", "val a = 1\n")
        val script = source("cart.test.ts", "test.only('a', () => {})\n")
        write("web/package.json", "{ \"devDependencies\": { \"jest\": \"30.0.0\" } }\n")
        write("other/package.json", "{ \"devDependencies\": { \"vitest\": \"3.0.0\" } }\n")

        val declared = context(listOf("web/package.json"))
        val undeclared = context(listOf("other/package.json", "missing/package.json"))

        assertThat(undeclared.applies("kotlin/junit5", junit)).isTrue()
        assertThat(undeclared.applies("kotlin/junit5", plain)).isFalse()
        assertThat(undeclared.applies("kotlin/jvm", plain)).isTrue()
        assertThat(undeclared.applies("kotlin/comments", plain)).isFalse()
        assertThat(undeclared.applies("kotlin/junit5", script)).isFalse()
        assertThat(undeclared.applies("kotlin/unknown", plain)).isFalse()
        assertThat(undeclared.applies("typescript/jest", script)).isFalse()
        assertThat(declared.applies("typescript/jest", script)).isTrue()
    }

    @Test
    fun `reads the configuration of a rule`() {
        val config =
            Config(
                mapOf("tests" to mapOf("rules" to mapOf("repeats-production-text" to mapOf("min-words" to 4L))))
            )
        val context = ScanContext(work, config, TestFiles(work, config), emptyList(), emptyList())

        assertThat(context.ruleConfig("repeats-production-text").int("min-words")).isEqualTo(4)
        assertThat(context.ruleConfig("fixed-sleep").int("min-words")).isNull()
    }
}

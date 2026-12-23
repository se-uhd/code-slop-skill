package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/** The data files that a production file names by its path, and the values that [DataFiles] reads from them. */
class DataFilesTest {
    @TempDir
    lateinit var root: Path

    private val files =
        listOf(
            "mac/products.tsv",
            "protocol/schema.json",
            "pi/server/protocol/schema.json",
            "scripts/repo/markdown-limits.json",
            "products.tsv"
        )

    private fun data(
        files: List<String> = this.files,
        config: Config = Config.EMPTY,
        texts: Map<String, String> = emptyMap()
    ) = DataFiles(files, TestFiles(root, config), config) { texts[it] }

    private fun source(
        path: String,
        text: String
    ) = SourceFile(path, Languages.of(path) { "#!/bin/bash" }!!, text)

    private fun named(
        path: String,
        text: String
    ): Set<String> = data().named(source(path, text))

    @Test
    fun `finds a data file by its path relative to the reader, to the root, or at the end of another path`() {
        val reads =
            listOf(
                Triple("bin/mac-check", $$"PRODUCTS_FILE=\"$SEUHD_INFRA_DIR/mac/products.tsv\"", "mac/products.tsv"),
                Triple("mac/agent.sh", $$"PRODUCTS_FILE=\"$REPO_DIR/mac/products.tsv\"", "mac/products.tsv"),
                Triple("tools/check.py", "path = \"mac/products.tsv\"", "mac/products.tsv"),
                Triple("mac/agent.sh", $$"PRODUCTS_FILE=\"$(dirname \"$0\")/products.tsv\"", "mac/products.tsv"),
                Triple(
                    "src/protocol/validate.ts",
                    "new URL(\"../../protocol/schema.json\", meta)",
                    "protocol/schema.json"
                ),
                Triple(
                    "scripts/repo/check.mjs",
                    "new URL('markdown-limits.json', meta)",
                    "scripts/repo/markdown-limits.json"
                ),
                Triple(
                    "pi/server/protocol/schema.go",
                    "x := \"schema.json is no object\"",
                    "pi/server/protocol/schema.json"
                ),
                Triple(
                    "tools/copy.py",
                    "other = base / \"server/protocol/schema.json\"",
                    "pi/server/protocol/schema.json"
                ),
                Triple("tools/root.py", "path = \"/opt/infra/products.tsv\"", "products.tsv")
            )

        for ((reader, line, data) in reads) {
            assertThat(named(reader, "$line\n")).describedAs("$reader: $line").contains(data)
        }
    }

    @Test
    fun `does not find a data file by the name of a file elsewhere, by a path out of the root, or in a comment`() {
        val script = $$"# reads mac/products.tsv\ncat \"$DIR/schema.json\" \"../../../markdown-limits.json\"\n"

        assertThat(named("bin/a.sh", script)).isEmpty()
        assertThat(named("tools/a.py", "x = \"markdown-limits.json\"\ny = \"repo/schema.json\"\n")).isEmpty()
    }

    @Test
    fun `reads the fields of each line of a table of tab-separated values`() {
        val values = DataFiles.values("mac/products.tsv", "postgres\t--version\tpostgresql\r\n\nredis\t\t-v\n")

        assertThat(values).containsExactly("postgres", "--version", "postgresql", "redis", "-v")
    }

    @Test
    fun `reads the quoted fields of a table of comma-separated values`() {
        val text = "name,text\r\na,\"one, two\"\nb,\"a \"\"quoted\"\" word\nover two lines\"\n"

        assertThat(DataFiles.values("data/table.CSV", text))
            .containsExactly("name", "text", "a", "one, two", "b", "a \"quoted\" word\nover two lines")
    }

    @Test
    fun `reads the strings of a JSON document without the names of its members and without numbers`() {
        val text =
            """{"type": "object", "properties": {"reason": {"description": "a close of the connection"}},""" +
                """ "enum": ["hello", "bye", 7, true, null, ["nested text"]]}"""

        assertThat(DataFiles.values("protocol/schema.json", text))
            .containsExactly("object", "a close of the connection", "hello", "bye", "nested text")
        assertThat(DataFiles.values("tsconfig.json", "{ // a comment\n}")).isEmpty()
        val deep = "[".repeat(100_000) + "\"x\"" + "]".repeat(100_000)
        assertThat(DataFiles.values("deep.json", deep)).containsExactly("x")
    }

    @Test
    fun `does not take a file in a directory of the tests or of the tools, or a generated file, as a data file`() {
        val paths =
            listOf(
                "tests/fixtures/feed.json",
                "src/test/resources/cases.json",
                ".claude/code-slop/baseline.csv",
                "web/node_modules/lib/package.json",
                "data/table.CSV"
            )
        val reader = source("bin/report.sh", paths.joinToString("\n") { "cat \"$it\"" } + "\n")

        assertThat(data(paths).of(listOf(reader))).containsExactly("data/table.CSV")
    }

    @Test
    fun `adds the files of tests data, names a glob without a data file, and reads the phrases of a file once`() {
        val config = Config(mapOf("tests" to mapOf("data" to listOf("docs/*.json", "docs/*.txt", "missing/*.tsv"))))
        val paths = listOf("docs/messages.json", "docs/notes.txt", "mac/products.tsv")
        val texts = mutableMapOf("docs/messages.json" to "{\"sent\": \"The message is on its way %s\"}")
        val data = data(paths, config, texts)

        val first = data.phrases("docs/messages.json")
        texts.clear()

        assertThat(data.of(emptyList())).containsExactly("docs/messages.json")
        assertThat(data.unmatched()).containsExactly("docs/*.txt", "missing/*.tsv")
        assertThat(first).containsExactly(Phrase("The message is on its way", after = true))
        assertThat(data.phrases("docs/messages.json")).isEqualTo(first)
        assertThat(data.phrases("mac/products.tsv")).isEmpty()
    }

    @Test
    fun `reads a data file by its extension in any case`() {
        val paths = listOf("a.tsv", "b/c.CSV", "d.Json", "e.jsonl", "f.yaml", "tsv", "g/json")

        assertThat(paths.filter(DataFiles::readable)).containsExactly("a.tsv", "b/c.CSV", "d.Json")
    }
}

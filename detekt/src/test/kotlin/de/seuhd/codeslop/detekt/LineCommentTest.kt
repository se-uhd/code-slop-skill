package de.seuhd.codeslop.detekt

import dev.detekt.api.Config
import dev.detekt.api.Finding
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.createFile

class LineCommentTest {
    @TempDir
    private lateinit var repository: Path

    private fun linesAndAdrs(
        code: String,
        rule: LineComment = LineComment(Config.empty)
    ): List<Pair<Int, String>> =
        rule.lintSourceIn(repository, code, "010", "017").map { finding ->
            finding.entity.location.source.line to ADR.findAll(finding.message).joinToString { it.value }
        }

    @Test
    fun `LineComment accepts a reference with a text to an ADR and an external constraint of up to three lines`() {
        val code =
            "// ADR-010 the limit of the checks\nval limit = 70\n\n// ADR-010 the checks, ADR-017 the comments\n" +
                "val both = 2\n\n// External: https://example.org/issue The library fails\n// for an empty list, " +
                "which the caller\n// cannot rule out.\nval list = listOf(1)"

        assertEquals(emptyList<Pair<Int, String>>(), linesAndAdrs(code))
    }

    @Test
    fun `LineComment reports a reference without a text and a reference to an ADR that does not exist`() {
        val code =
            "// ADR-010\nval a = 1\n\n// ADR-010, ADR-017\nval b = 2\n\n// ADR-011 a text\nval c = 3\n\n" +
                "// ADR-010 a text, ADR-999 another\nval d = 4\n\n// ADR-0101 four digits\nval e = 5"

        assertEquals(
            listOf(1 to NO_ADR, 4 to NO_ADR, 7 to "ADR-011", 10 to "ADR-999", 13 to "ADR-0101"),
            linesAndAdrs(code)
        )
    }

    @Test
    fun `LineComment reports other line comments and block comments`() {
        val code = "// Sets the limit.\nval limit = 70\n\n/* A block. */\nval other = 1\n\nval x = 1 // why"

        assertEquals(listOf(1 to NO_ADR, 4 to NO_ADR, 7 to NO_ADR), linesAndAdrs(code))
    }

    @Test
    fun `LineComment reports an external constraint of four lines and an ADR reference with a second line`() {
        val code =
            "// External: https://example.org a\n// b\n// c\n// d\nval x = 1\n\n// ADR-010 the limit\n// The limit." +
                "\nval y = 2"

        assertEquals(listOf(1 to NO_ADR, 7 to NO_ADR), linesAndAdrs(code))
    }

    @Test
    fun `LineComment reads the line limit for constraints and suppression comments from the configuration`() {
        val strict = LineComment(RuleConfig(mapOf("maxLines" to 1)))
        val code =
            "// External: https://example.org a\nval a = 1\n\n// External: https://example.org a\n// b\nval b = 2\n\n" +
                "// ADR-010 code-slop: allow fixed-sleep the server\n// answers late\nval c = 3"

        assertEquals(listOf(4 to NO_ADR, 8 to NO_ADR), linesAndAdrs(code, strict))
    }

    @Test
    fun `LineComment reports a suppression comment outside a reference, and a group that ends with one`() {
        val code =
            "// code-slop: allow repeats-production-text the message is the contract\nval a = 1\n\n" +
                "// This comment narrates the code.\n// code-slop: allow\nval b = 2\n\n" +
                "/* A block comment. code-slop: follows */\nval c = 3"

        assertEquals(listOf(1 to NO_ADR, 4 to NO_ADR, 8 to NO_ADR), linesAndAdrs(code))
    }

    @Test
    fun `LineComment accepts a suppression comment inside a reference to an ADR`() {
        val code =
            "// ADR-010 code-slop: allow boundary-from-production-constant the constant is the requirement\n" +
                "val b = 2"

        assertEquals(emptyList<Pair<Int, String>>(), linesAndAdrs(code))
    }

    @Test
    fun `LineComment accepts a reference of two or three lines whose first line holds a suppression comment`() {
        val code =
            "// ADR-010 code-slop: allow boundary-from-production-constant the constant\n// is the requirement\n" +
                "val b = 2\n\n// ADR-010 code-slop: allow-file fixed-sleep the server\n// answers late\n" +
                "// on purpose\nval c = 3"

        assertEquals(emptyList<Pair<Int, String>>(), linesAndAdrs(code))
    }

    @Test
    fun `LineComment reports a reference of four lines, with or without a suppression comment`() {
        val code =
            "// ADR-010 code-slop: allow fixed-sleep the server\n// answers\n// late\n// on purpose\nval a = 1\n\n" +
                "// ADR-010 the server\n// answers\n// late\n// on purpose\nval b = 2"

        assertEquals(listOf(1 to NO_ADR, 7 to NO_ADR), linesAndAdrs(code))
    }

    @Test
    fun `LineComment reports a reference of two lines without a suppression comment, and checks the ADR with one`() {
        val code =
            "// ADR-010 the limit\n// The limit.\nval a = 1\n\n" +
                "// ADR-099 code-slop: allow fixed-sleep the server\n// answers late\nval b = 2"

        assertEquals(listOf(1 to NO_ADR, 5 to "ADR-099"), linesAndAdrs(code))
    }

    @Test
    fun `LineComment reports an external constraint that a block comment continues`() {
        val code = "// External: https://example.org/issue The library fails\n/* for an empty list. */\nval list = 1"

        assertEquals(listOf(1 to NO_ADR), linesAndAdrs(code))
    }

    @Test
    fun `LineComment accepts a reference whose text is one word or starts with a number`() {
        val code = "// ADR-010 limits\nval a = 1\n\n// ADR-010 2 checks\nval b = 2"

        assertEquals(emptyList<Pair<Int, String>>(), linesAndAdrs(code))
    }

    @Test
    fun `LineComment reports a reference whose text has no word`() {
        assertEquals(listOf(1 to NO_ADR), linesAndAdrs("// ADR-010 -\nval a = 1"))
    }

    @Test
    fun `LineComment reports an external constraint in a block comment`() {
        val code = "/* External: https://example.org/issue The library fails for an empty list. */\nval list = 1"

        assertEquals(listOf(1 to NO_ADR), linesAndAdrs(code))
    }

    @Test
    fun `LineComment counts only the Markdown files named after a number as ADRs`() {
        val decisions = repository.resolve("doc/adr").createDirectories()
        decisions.resolve("011-diagram.png").createFile()
        decisions.resolve("012.md").createFile()

        val code = "// ADR-011 the diagram\nval a = 1\n\n// ADR-012 the record\nval b = 2"

        assertEquals(listOf(1 to "ADR-011", 4 to "ADR-012"), linesAndAdrs(code))
    }

    @Test
    fun `LineComment accepts the four digits of adr-tools and MADR and compares the numbers of the ADRs`() {
        val decisions = repository.resolve("doc/adr").createDirectories()
        decisions.resolve("0001-record-architecture-decisions.md").createFile()

        val code =
            "// ADR-0001 the record\nval a = 1\n\n// ADR-001 the same record\nval b = 2\n\n" +
                "// ADR-0002 the next\nval c = 3"

        assertEquals(listOf(7 to "ADR-0002"), linesAndAdrs(code))
    }

    @Test
    fun `LineComment reads the folder of the ADRs from the configuration`() {
        val configured = LineComment(RuleConfig(mapOf("adrDirectory" to "docs/decisions")))
        repository
            .resolve("docs/decisions")
            .createDirectories()
            .resolve("021-a-decision.md")
            .createFile()

        val code = "// ADR-021 the decision\nval a = 1\n\n// ADR-010 the limit\nval b = 2"

        assertEquals(listOf(4 to "ADR-010"), linesAndAdrs(code, configured))
    }

    @Test
    fun `LineComment reports every reference to an ADR when no folder of ADRs exists`() {
        val configured = LineComment(RuleConfig(mapOf("adrDirectory" to "missing")))

        assertEquals(listOf(1 to "ADR-010"), linesAndAdrs("// ADR-010 the limit\nval a = 1", configured))
    }

    @Test
    fun `LineComment without adrDirectory takes the first folder of ADRs that exists and names only this folder`() {
        val folders = listOf("docs/adr", "doc/adr", "docs/decisions", "doc/decisions")
        val code = "// ADR-012 the limit\nval a = 1\n\n// ADR-013 the next\nval b = 2"

        val reported =
            folders.mapIndexed { first, folder ->
                val root = repository.resolve("repository-$first")
                folders.drop(first + 1).forEach { root.resolve(it).createDirectories() }
                LineComment(Config.empty).lintSourceIn(root, code, "012", folder = folder).map { finding ->
                    finding.entity.location.source.line to foldersIn(finding.message)
                }
            }

        assertEquals(folders.map { listOf(4 to listOf(it)) }, reported)
    }

    @Test
    fun `LineComment without adrDirectory and without a folder of ADRs names each folder that it looked for`() {
        val rule = LineComment(Config.empty)

        val finding = rule.lintSourceIn(repository, "// ADR-010 the limit\nval a = 1", folder = "records").single()

        assertEquals(1, finding.entity.location.source.line)
        assertEquals(listOf("docs/adr", "doc/adr", "docs/decisions", "doc/decisions"), foldersIn(finding.message))
    }

    @Test
    fun `LineComment without adrDirectory takes the folder of ADRs that is nearest to the file`() {
        repository.resolve("docs/adr").createDirectories()
        val module = repository.resolve("module")

        val findings = LineComment(Config.empty).lintSourceIn(module, "// ADR-012 the limit\nval a = 1", "012")

        assertEquals(emptyList<Finding>(), findings)
    }

    private fun foldersIn(message: String): List<String> = FOLDER.findAll(message).map { it.value }.toList()

    private companion object {
        const val NO_ADR = ""
        val ADR = Regex("""ADR-\d+""")
        val FOLDER = Regex("""docs?/(?:adr|decisions)""")
    }
}

package de.seuhd.codeslop.cli.catalog

import de.seuhd.codeslop.cli.Cli
import de.seuhd.codeslop.cli.Terminal
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.support.OutputRows
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path

/**
 * `code-slop suggest-tools`: the tools of the profiles that apply and that the repository neither runs nor declines.
 */
class ToolSuggestionsTest {
    @TempDir
    lateinit var root: Path

    private val out = ByteArrayOutputStream()
    private val err = ByteArrayOutputStream()

    private fun write(
        path: String,
        text: String
    ) {
        Files.createDirectories(root.resolve(path).parent)
        Files.writeString(root.resolve(path), text)
    }

    private fun tools(vararg args: String): Pair<Int, List<String>> {
        val terminal = Terminal(PrintStream(out), PrintStream(err), root, ByteArrayInputStream(ByteArray(0)))
        val code = Cli(terminal).run(listOf("suggest-tools", "--root", root.toString()) + args)
        assertThat(OutputRows.kinds(out.toString())).allMatch { it == "tool" }
        return code to
            out
                .toString()
                .lines()
                .filter { it.isNotBlank() }
                .map { it.removePrefix("[tool] ").substringBefore(" (") }
    }

    @Test
    fun `names the tools of the profiles of the languages and the files of the repository`() {
        write("Dockerfile", "FROM debian:12\n")
        write("README.md", "# Readme\n")

        val [code, tools] = tools()

        assertThat(code).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(tools).containsExactlyInAnyOrder("hadolint", "markdownlint-cli2", "PyMarkdown", "Vale")
        assertThat(err.toString()).isEmpty()
    }

    @Test
    fun `names each tool with its profile, the rule IDs that it decides parts of, and its rules, also in its note`() {
        write("Dockerfile", "FROM debian:12\n")
        val profile = Profile.bundled.single { it.id == "dockerfile/comments" }
        val native = profile.config.tables("native").single { it.string("tool") == "hadolint" }
        val covers = checkNotNull(native.strings("covers"))
        val rules = checkNotNull(native.strings("rules"))

        val suggestions = ToolSuggestions(root, Config.EMPTY)
        val tool = suggestions.tools.single { it.name == "hadolint" }

        assertThat(tool.profile).isEqualTo(profile.id)
        assertThat(tool.covers).isNotEmpty().containsExactlyElementsOf(covers)
        assertThat(tool.rules).isNotEmpty().containsExactlyElementsOf(rules)
        assertThat(suggestions.check().notes.single { it.startsWith("[tool] hadolint ") })
            .contains("(${profile.id})", *covers.toTypedArray(), *rules.toTypedArray())
    }

    @Test
    fun `leaves out the others of the group of a tool that runs, and names a tool of no group`() {
        write("Dockerfile", "FROM debian:12\n")
        write("README.md", "# Readme\n")
        write(".markdownlint-cli2.yaml", "config: {}\n")

        val [code, tools] = tools()

        assertThat(code).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(tools).containsExactly("hadolint", "Vale")
    }

    @Test
    fun `names the configuration file at its path in a finding`() {
        write("Dockerfile", "FROM debian:12\n")
        write("config/code-slop.toml", "[tools]\ndeclined = [{ tool = \"hadolint\" }]\n")
        val real = root.toRealPath()

        val result = ToolSuggestions(real, Config.load(real)).check()

        assertThat(result.issues.map { it.path }).containsExactly("config/code-slop.toml")
    }

    @Test
    fun `leaves out a tool that the repository runs or declines, and the others of its group`() {
        write("Dockerfile", "FROM debian:12\n")
        write("README.md", "# Readme\n")
        write(".markdownlint-cli2.yaml", "config: {}\n")
        write(".vale.ini", "StylesPath = styles\n")
        write("code-slop.toml", "[tools]\ndeclined = [{ tool = \"hadolint\", reason = \"no Docker in CI\" }]\n")

        val [code, tools] = tools()

        assertThat(code).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(tools).isEmpty()
    }

    @Test
    fun `reads the declined tools of the configuration file that --config names`() {
        write("Dockerfile", "FROM debian:12\n")
        write(".markdownlint-cli2.yaml", "config: {}\n")
        write("tools/checks.toml", "[tools]\ndeclined = [{ tool = \"hadolint\", reason = \"no Docker in CI\" }]\n")

        val [code, tools] = tools("--config", "tools/checks.toml")

        assertThat(code).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(tools).isEmpty()
    }

    @Test
    fun `declines a tool whose name has blanks around it`() {
        write("Dockerfile", "FROM debian:12\n")
        write("code-slop.toml", "[tools]\ndeclined = [{ tool = \" hadolint \", reason = \"no Docker in CI\" }]\n")

        val result = ToolSuggestions(root, Config.load(root)).check()

        assertThat(result.issues).isEmpty()
        assertThat(result.notes).noneMatch { it.startsWith("[tool] hadolint ") }
    }

    @Test
    fun `refuses a declined tool without a reason and one that no profile names, each under its key`() {
        write("Dockerfile", "FROM debian:12\n")
        write(
            "code-slop.toml",
            "[tools]\ndeclined = [{ tool = \"hadolint\" }, { tool = \"hadolynt\", reason = \"a typo\" }]\n"
        )

        val [code, tools] = tools()

        assertThat(code).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(tools).containsExactly("hadolint")
        assertThat(
            OutputRows.kinds(err.toString())
        ).containsExactly("declined-tool-without-reason", "unknown-declined-tool")
        assertThat(issues()).satisfiesExactly(
            { [place, key, message] ->
                assertThat(place to key).isEqualTo("code-slop.toml" to "[tools.declined] reason")
                assertThat(message).contains("hadolint")
            },
            { [place, key, message] ->
                assertThat(place to key).isEqualTo("code-slop.toml" to "[tools.declined] tool")
                assertThat(message).contains("hadolynt")
            }
        )
    }

    private fun issues(): List<Triple<String, String, String>> =
        err.toString().lines().filter { it.isNotBlank() }.map { line ->
            val [place, row] = line.split(": ", limit = 2)
            val message = row.substringAfter("] ")
            Triple(place, message.split(' ').take(2).joinToString(" "), message)
        }

    @Test
    fun `counts a reason without a letter as none, and still names the tool`() {
        write("Dockerfile", "FROM debian:12\n")
        write("code-slop.toml", "[tools]\ndeclined = [{ tool = \"hadolint\", reason = \"-\" }]\n")

        val [code, tools] = tools()

        assertThat(code).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(tools).containsExactly("hadolint")
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "[tools]\ndeclined = \"hadolint\"\n",
            "[tools]\ndeclined = [\"hadolint\"]\n",
            "[tools.declined]\ntool = \"hadolint\"\n"
        ]
    )
    fun `fails with exit code 2 on a declined that is no array of tables, and names the key`(toml: String) {
        write("Dockerfile", "FROM debian:12\n")
        write("code-slop.toml", toml)

        val [code, tools] = tools()

        assertThat(code).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(tools).isEmpty()
        assertThat(OutputRows.kinds(err.toString())).containsExactly("invalid-setting")
        assertThat(issues().map { [place, key] -> place to key })
            .containsExactly("code-slop suggest-tools" to "[tools] declined")
    }

    @Test
    fun `names a tool of a test profile only for a test file that the profile applies to`() {
        write("src/test/kotlin/OrderTest.kt", "import org.junit.jupiter.api.Test\n\nclass OrderTest\n")
        write("build.gradle.kts", "plugins { kotlin(\"jvm\") }\n")

        val names = ToolSuggestions(root, Config.EMPTY).tools.map { Triple(it.name, it.profile, it.runs) }

        assertThat(names.filter { it.first == "detekt" })
            .containsExactly(Triple("detekt", "kotlin/junit5", false), Triple("detekt", "kotlin/jvm", false))
        write("build.gradle.kts", "plugins { id(\"dev.detekt\") }\n")
        assertThat(ToolSuggestions(root, Config.EMPTY).tools.filter { it.name == "detekt" })
            .isNotEmpty()
            .allMatch { it.runs }
    }
}

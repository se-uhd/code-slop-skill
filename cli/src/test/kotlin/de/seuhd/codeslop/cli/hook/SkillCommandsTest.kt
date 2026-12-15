package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.vendor.Vendor
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.name
import kotlin.io.path.readText

/**
 * The commands of the skills run without a question in a repository that requires review records (ADR 016). Each `sh`
 * block of a `SKILL.md` goes to the guard as the agent writes it. It has literal paths for the placeholders that the
 * skill defines elsewhere, such as `<skill-dir>`, and for its variables, such as `$scratch`, or it keeps the variables.
 */
class SkillCommandsTest {
    @TempDir
    lateinit var work: Path

    private val skills: Path = Path.of(System.getProperty("user.dir")).parent.resolve("plugins/code-slop/skills")

    private val repository by lazy {
        Repository(work.resolve("repo")).apply {
            write("code-slop.toml", "[review]\nrequired = true\n")
            write(RUNNER, Vendor(root, Config.EMPTY, version = "1").files().getValue(RUNNER))
            commit()
        }
    }

    // ADR-016 the block with a literal path or word for each placeholder and, with literal, for each variable that the
    // block does not assign, as the agent writes it
    private fun written(
        skill: String,
        block: String,
        literal: Boolean
    ): String {
        val scratch = work.resolve("scratch")
        val assigned = ASSIGNED.findAll(block).map { it.groupValues[2] }.toSet()
        val values =
            mapOf(
                "scratch" to "$scratch",
                "root" to "${repository.root}",
                "record" to RECORD,
                "report" to "$scratch/report.md",
                "skill-dir" to ".claude/skills/$skill"
            ) + PLACEHOLDERS
        val variables =
            VARIABLE.replace(block) { match ->
                val name = match.groupValues[1]
                if (name in assigned || !literal) match.value else values[name] ?: "$scratch/$name"
            }
        return PLACEHOLDER.replace(variables) { values[it.groupValues[1]] ?: "x" }
    }

    @ParameterizedTest
    @ValueSource(booleans = [true, false])
    fun `passes each sh block of the skills under Claude Code and Codex, with literal paths or its variables`(
        literal: Boolean
    ) {
        val dirs = Files.list(skills).use { it.toList() }.filter { Files.isRegularFile(it.resolve(SKILL)) }
        val blocks =
            dirs.flatMap { dir ->
                val text = dir.resolve(SKILL).readText()
                BLOCK.findAll(text).map { written(dir.name, it.groupValues[1].trimIndent(), literal) }.toList()
            }

        val answers =
            blocks.flatMap { block ->
                listOf("claude", "codex").map { client ->
                    val event = Events.parse(client, "pre-tool-use-bash", repository.root, command = block)
                    block to Dispatcher(repository.root).handle(event).stdout
                }
            }

        assertThat(blocks).hasSizeGreaterThan(MIN_BLOCKS)
        assertThat(answers).allSatisfy { (_, stdout) -> assertThat(stdout).isEmpty() }
    }

    private companion object {
        const val RUNNER = ".claude/hooks/code-slop.sh"
        const val SKILL = "SKILL.md"
        const val RECORD = "20261212T040922Z"
        const val MIN_BLOCKS = 10
        val BLOCK = Regex("^ *```sh\\n(.*?)^ *```$", setOf(RegexOption.MULTILINE, RegexOption.DOT_MATCHES_ALL))
        val ASSIGNED = Regex("""(^|[;&|]\s*)([A-Za-z_][A-Za-z0-9_]*)=""", RegexOption.MULTILINE)
        val VARIABLE = Regex("""\$\{?([A-Za-z_][A-Za-z0-9_]*)}?""")
        val PLACEHOLDER = Regex("""<([a-z][a-z -]*)>""")
        val PLACEHOLDERS =
            mapOf("command" to "scan-tests", "base" to "main", "target" to "HEAD", "kind" to "short", "run id" to "r1")
    }
}

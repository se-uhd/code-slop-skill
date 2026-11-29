package de.seuhd.codeslop.cli.vendor

import de.seuhd.codeslop.cli.catalog.Resources
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.support.Repository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

/**
 * The copy that `vendor` writes for Claude Code, Codex, and pi. Each client gets a skills directory, each copy of a
 * skill names the shared catalog, and the files that run the launcher name its configured path.
 */
class VendorClientsTest {
    @TempDir
    lateinit var work: Path

    private val repository by lazy { Repository(work.resolve("repo")) }

    private fun vendor(vararg entries: Pair<String, Any>): Vendor {
        if (!Files.exists(repository.root.resolve("src/test/kotlin/ATest.kt"))) {
            repository.write("src/test/kotlin/ATest.kt", "class ATest\n")
            repository.commit()
        }
        return Vendor(repository.root, Config(mapOf("vendor" to mapOf(*entries))), Resources.bundled(), "1")
    }

    @Test
    fun `copies the skills for Claude Code to claude skills and for Codex and pi to agents skills`() {
        val files = vendor().files()

        val claude = files.getValue(".claude/skills/review-tests/SKILL.md")
        val agents = files.getValue(".agents/skills/review-tests/SKILL.md")

        assertThat(claude).contains("`<skill-dir>/../../code-slop/catalog/`")
        assertThat(agents).contains("`<skill-dir>/../../../.claude/code-slop/catalog/`")
        assertThat(agents).doesNotContain("<skill-dir>/../../code-slop/catalog/")
        assertThat(files.keys).contains(".agents/skills/review-tests-diff/SKILL.md")
    }

    @Test
    fun `takes one skills directory or a list of them`() {
        val one = vendor("skills-dir" to "tools/agent/skills").files()
        val two = vendor("skills-dir" to listOf(".claude/skills", "skills")).files().keys

        assertThat(one.getValue("tools/agent/skills/review-tests/SKILL.md"))
            .contains("`<skill-dir>/../../../../.claude/code-slop/catalog/`")
        assertThat(one.keys).noneMatch { it.startsWith(".claude/skills/") || it.startsWith(".agents/") }
        assertThat(two).contains(".claude/skills/review-tests/SKILL.md", "skills/review-tests/SKILL.md")
    }

    @Test
    fun `writes the configured launcher into the pi extension and puts the runner next to it`() {
        val files = vendor("launcher" to "tools/hooks/code-slop-hook.sh").files()

        assertThat(files.keys).contains("tools/hooks/code-slop-hook.sh", "tools/hooks/code-slop.sh")
        assertThat(files.keys).noneMatch { it.startsWith(".claude/hooks/") }
        assertThat(files.getValue(".pi/extensions/code-slop.ts"))
            .contains("\"tools/hooks/code-slop-hook.sh\"")
            .doesNotContain(".claude/hooks/code-slop-hook.sh")
    }

    @Test
    fun `refuses a runner away from the launcher, a launcher that a template cannot hold, and pi without a launcher`() {
        val away = vendor("launcher" to "tools/code-slop-hook.sh", "runner" to "bin/code-slop.sh").write()
        val quoted = vendor("launcher" to "tools/my \"hook\".sh").write()
        val alone = vendor("launcher" to "").write()

        assertThat(listOf(away, quoted, alone)).allSatisfy {
            assertThat(it.exitCode).isEqualTo(CheckResult.EXIT_FAILURE)
        }
        assertThat(away.failures.single()).contains("tools/code-slop.sh")
        assertThat(alone.failures.single()).contains("pi extension")
    }

    @Test
    fun `notes the copies that Git ignores, and the check fails on them`() {
        repository.write(".gitignore", "# local files\n.claude/\n")
        repository.write("src/test/kotlin/ATest.kt", "class ATest\n")
        repository.commit()

        val written = vendor("registrations" to emptyList<String>()).write()
        val checked = vendor("registrations" to emptyList<String>()).check()

        assertThat(written.exitCode).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(written.notes).anyMatch { it.contains(".gitignore:2") && it.contains(".claude/") }
        assertThat(checked.violations).singleElement().satisfies({
            assertThat(it.message).contains(".gitignore:2")
        })
    }

    @Test
    fun `names how many more copies a rule of Git ignores`() {
        repository.write(".gitignore", ".pi/\n.agents/skills/review-tests/\n")
        repository.write("src/test/kotlin/ATest.kt", "class ATest\n")
        repository.commit()

        val notes = vendor("registrations" to emptyList<String>()).write().notes.filter { it.startsWith("Git ignores") }

        val skill = notes.single { ".gitignore:2: .agents/skills/review-tests/" in it }

        assertThat(notes).hasSize(2)
        assertThat(notes.single { ".gitignore:1: .pi/" in it }).doesNotContain(" more ")
        assertThat(skill).contains(".agents/skills/review-tests/SKILL.md", " 1 more ").doesNotContain("report-template")
    }
}

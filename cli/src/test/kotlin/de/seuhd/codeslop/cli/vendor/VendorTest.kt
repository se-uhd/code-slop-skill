package de.seuhd.codeslop.cli.vendor

import de.seuhd.codeslop.cli.catalog.Resources
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.support.Repository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class VendorTest {
    @TempDir
    lateinit var work: Path

    private val repository by lazy { Repository(work.resolve("repo")) }
    private val plugin by lazy { work.resolve("plugin") }

    @BeforeEach
    fun plugin() {
        write("hooks/code-slop-hook.sh", "#!/bin/sh\nexit 0\n")
        write("hooks/pi-extension.ts", "export default function () {}\n")
        write("skills/review-tests/SKILL.md", "# review\n")
        write("skills/review-tests-diff/SKILL.md", "# diff\n")
        write("rules/tests.toml", "[[rule]]\nid = \"T1\"\n")
        write("profiles/kotlin/junit5/profile.toml", "title = \"JUnit\"\n")
        write("profiles/go/testing/profile.toml", "title = \"testing\"\n")
        repository.write("src/test/kotlin/ATest.kt", "class ATest\n")
        repository.commit()
    }

    private fun write(
        path: String,
        text: String
    ) {
        Files.createDirectories(plugin.resolve(path).parent)
        Files.writeString(plugin.resolve(path), text)
    }

    private fun vendor(version: String = "1") = Vendor(repository.root, Config.EMPTY, Resources(plugin), version)

    @Test
    fun `copies the launchers, the skills, and the profiles of the languages of the repository`() {
        vendor().write()

        assertThat(Files.isExecutable(repository.root.resolve(".claude/hooks/code-slop-hook.sh"))).isTrue()
        assertThat(repository.root.resolve(".pi/extensions/code-slop.ts")).exists()
        assertThat(repository.root.resolve(".claude/code-slop/catalog/rules/tests.toml")).exists()
        assertThat(repository.root.resolve(".claude/code-slop/catalog/profiles/kotlin/junit5/profile.toml")).exists()
        assertThat(repository.root.resolve(".claude/code-slop/catalog/profiles/go")).doesNotExist()
        assertThat(repository.root.resolve(".claude/skills/review-tests/catalog")).doesNotExist()
        assertThat(repository.root.resolve(".claude/code-slop/vendor.tsv")).exists()
        assertThat(vendor().check().exitCode).isEqualTo(CheckResult.EXIT_CLEAN)
    }

    @Test
    fun `keeps LF in the launcher of a clone that converts line endings`() {
        vendor().write()
        repository.commit()
        val clone = work.resolve("clone")

        repository.git("-c", "core.autocrlf=true", "clone", "-q", repository.root.toString(), clone.toString())

        assertThat(Files.readString(clone.resolve(".claude/hooks/code-slop-hook.sh"))).doesNotContain("\r")
    }

    @Test
    fun `fails the check and refuses to write after an edit of a copy`() {
        vendor().write()
        repository.write(".claude/skills/review-tests/SKILL.md", "# edited\n")

        val check = vendor().check()
        val write = vendor().write()

        assertThat(check.violations.map { it.path }).containsExactly(".claude/skills/review-tests/SKILL.md")
        assertThat(write.exitCode).isEqualTo(CheckResult.EXIT_VIOLATIONS)
    }

    @Test
    fun `fails the check when another version writes other files`() {
        vendor().write()
        write("skills/review-tests/SKILL.md", "# review, version 2\n")

        assertThat(
            vendor("2").check().violations.map { it.path }
        ).containsExactly(".claude/skills/review-tests/SKILL.md")
    }

    @Test
    fun `deletes the copies that a new version drops`() {
        vendor().write()
        Files.delete(plugin.resolve("skills/review-tests-diff/SKILL.md"))

        vendor("2").write()

        assertThat(repository.root.resolve(".claude/skills/review-tests-diff")).doesNotExist()
        assertThat(vendor("2").check().exitCode).isEqualTo(CheckResult.EXIT_CLEAN)
    }

    @Test
    fun `leaves out a launcher that the configuration turns off`() {
        val config = Config(mapOf("vendor" to mapOf("pi-extension" to "", "skills" to listOf("review-tests"))))

        Vendor(repository.root, config, Resources(plugin), "1").write()

        assertThat(repository.root.resolve(".pi/extensions/code-slop.ts")).doesNotExist()
        assertThat(repository.root.resolve(".claude/skills/review-tests-diff")).doesNotExist()
    }

    @Test
    fun `copies only the parts of the catalogs that the configuration names`() {
        val config = Config(mapOf("vendor" to mapOf("catalog" to listOf("rules"))))

        val files = Vendor(repository.root, config, Resources(plugin), "1").files().keys

        assertThat(files).contains(".claude/code-slop/catalog/rules/tests.toml")
        assertThat(files).noneMatch { it.startsWith(".claude/code-slop/catalog/profiles/") }
    }

    @Test
    fun `copies the skills, the rules, and the launcher of the bundled plugin`() {
        val files = Vendor(repository.root, Config.EMPTY, Resources.bundled(), "1").files()

        assertThat(files.keys).contains(
            ".claude/hooks/code-slop-hook.sh",
            ".claude/skills/review-tests/SKILL.md",
            ".claude/code-slop/catalog/rules/tests.toml",
            ".claude/code-slop/catalog/profiles/kotlin/junit5/profile.toml"
        )
        assertThat(files.getValue(".claude/hooks/code-slop-hook.sh")).startsWith("#!/bin/sh")
    }
}

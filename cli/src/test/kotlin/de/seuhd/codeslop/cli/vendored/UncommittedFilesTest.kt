package de.seuhd.codeslop.cli.vendored

import de.seuhd.codeslop.cli.Cli
import de.seuhd.codeslop.cli.Terminal
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.support.InstallLayout
import de.seuhd.codeslop.cli.support.OutputRows
import de.seuhd.codeslop.cli.support.Repository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions

/**
 * The files that `install-vendored-copy` would overwrite with other content or delete although HEAD does not hold their
 * content. Without `--force`, the command names each of them and changes nothing.
 */
class UncommittedFilesTest {
    @TempDir
    lateinit var work: Path

    private val repository by lazy {
        Repository(work.resolve("repo")).apply { write("code-slop.toml", CONFIGURATION) }
    }

    private class Ended(
        val code: Int,
        val notes: List<Pair<String?, String>>,
        val errors: List<Pair<String?, String>>
    )

    private fun run(
        vararg args: String,
        root: Path = repository.root
    ): Ended {
        val out = ByteArrayOutputStream()
        val err = ByteArrayOutputStream()
        val terminal = Terminal(PrintStream(out), PrintStream(err), root, ByteArrayInputStream(ByteArray(0)))
        val code = Cli(terminal).run(args.toList() + listOf("--root", root.toString()))
        return Ended(code, OutputRows.placesAndKinds(out.toString()), OutputRows.placesAndKinds(err.toString()))
    }

    private fun install(vararg options: String) = run("install-vendored-copy", *options)

    private fun installed() {
        assertThat(install().code).isEqualTo(CheckResult.EXIT_CLEAN)
    }

    private fun file(path: String): Path = repository.root.resolve(path)

    private fun link(
        path: String,
        target: String
    ) {
        Files.createDirectories(file(path).parent)
        Files.deleteIfExists(file(path))
        Files.createSymbolicLink(file(path), Path.of(target))
    }

    private fun files(): Map<String, String> =
        Files.walk(repository.root).use { paths ->
            paths
                .filter { !Files.isDirectory(it) && !it.startsWith(file(".git")) }
                .toList()
                .associate { "$it" to Files.readString(it) }
        }

    @Test
    fun `refuses each file whose content HEAD lacks and changes nothing, and --force overwrites and deletes them`() {
        repository.write(".gitignore", "*.log\n")
        installed()
        repository.write("$SKILL_DIR/edited.md", "first\n")
        repository.write("$SKILL_DIR/committed.md", "committed\n")
        repository.commit()
        Files.delete(file("$DIR/hooks/pre-push"))
        repository.write("$DIR/rules/staged.toml", "# a new file\n")
        repository.write(MARKDOWN_RULES, "# a change\n")
        repository.git("add", "$DIR/rules")
        repository.write(TEST_RULES, "# a change\n")
        repository.write("$DIR/.gitattributes", "*.sh text\n")
        repository.write("$SKILL_DIR/edited.md", "second\n")
        repository.write("$SKILL_DIR/my-notes.md", "untracked\n")
        repository.write("$SKILL_DIR/run.log", "ignored\n")
        val overwritten = listOf(MARKDOWN_RULES, TEST_RULES, "$DIR/.gitattributes")
        val deleted = listOf("$DIR/rules/staged.toml") + listOf("edited.md", "my-notes.md", "run.log").map(::inSkill)
        val before = files()

        val refused = install()

        assertThat(refused.code).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(refused.errors)
            .containsExactlyInAnyOrderElementsOf((overwritten + deleted).map { it to "uncommitted-file" })
        assertThat(refused.notes).isEmpty()
        assertThat(files()).isEqualTo(before)
        val forced = install("--force")
        assertThat(forced.code).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(forced.errors).isEmpty()
        assertThat(forced.notes).containsExactlyInAnyOrderElementsOf(
            (deleted + inSkill("committed.md")).map { it to "deleted-file" } +
                (overwritten + "$DIR/hooks/pre-push").map { it to "written-file" }
        )
        assertThat(run("check-vendored-copy").code).isEqualTo(CheckResult.EXIT_CLEAN)
    }

    @ParameterizedTest
    @ValueSource(strings = ["", "packages/app/"])
    fun `overwrites and deletes a file whose content HEAD holds, without --force, also below a subfolder`(
        folder: String
    ) {
        val root = repository.write("${folder}code-slop.toml", CONFIGURATION).parent
        run("install-vendored-copy", root = root)
        repository.write("$folder$TEST_RULES", "# the rules of an earlier release\n")
        repository.write("$folder$SKILL_DIR/old.md", "a file of an earlier release\n")
        repository.commit()

        val upgraded = run("install-vendored-copy", root = root)

        assertThat(upgraded.code).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(upgraded.errors).isEmpty()
        assertThat(upgraded.notes)
            .containsExactlyInAnyOrder("$SKILL_DIR/old.md" to "deleted-file", TEST_RULES to "written-file")
    }

    @Test
    fun `accepts an uncommitted file with the content of this version, also one that lacks the executable bit`() {
        installed()
        Files.setPosixFilePermissions(file(WRAPPER), PosixFilePermissions.fromString("rw-r--r--"))

        val again = install()

        assertThat(again.code).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(again.notes).containsExactly(WRAPPER to "written-file")
        assertThat(Files.isExecutable(file(WRAPPER))).isTrue()
    }

    @ParameterizedTest
    @CsvSource("true, ''", "false, '*.toml text eol=crlf'")
    fun `takes a file whose line endings a checkout converted as committed, and an edit of it not`(
        autocrlf: String,
        attributes: String
    ) {
        repository.write(".gitattributes", "$attributes\n")
        installed()
        repository.write(TEST_RULES, "# the rules\n# of an earlier release\n")
        repository.commit()
        repository.git("config", "core.autocrlf", autocrlf)
        Files.delete(file(TEST_RULES))
        repository.git("checkout", "--", TEST_RULES)
        val converted = Files.readString(file(TEST_RULES))
        repository.write(TEST_RULES, "$converted# edited\r\n")

        val edited = install()
        repository.write(TEST_RULES, converted)
        val committed = install()

        assertThat(converted).contains("\r\n")
        assertThat(edited.code).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(edited.errors).containsExactly(TEST_RULES to "uncommitted-file")
        assertThat(committed.code).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(committed.notes).containsExactly(TEST_RULES to "written-file")
    }

    @Test
    fun `takes a file that HEAD holds with CRLF line endings as committed when Git would store it with LF`() {
        installed()
        repository.write(TEST_RULES, "# the rules\r\n# of an earlier release\r\n")
        repository.commit()
        repository.git("config", "core.autocrlf", "true")

        val upgraded = install()

        assertThat(upgraded.code).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(upgraded.notes).containsExactly(TEST_RULES to "written-file")
    }

    @Test
    fun `refuses to delete a link that HEAD lacks or holds with another target, and deletes a committed one`() {
        installed()
        repository.write("docs/a.md", "a\n")
        repository.write("docs/b.md", "b\n")
        link("$SKILL_DIR/committed.md", "../../../docs/a.md")
        link("$SKILL_DIR/changed.md", "../../../docs/a.md")
        repository.commit()
        link("$SKILL_DIR/changed.md", "../../../docs/b.md")
        link("$SKILL_DIR/untracked.md", "../../../docs/a.md")
        val changed = listOf("changed.md", "untracked.md").map(::inSkill)

        val refused = install()

        assertThat(refused.code).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(refused.errors).containsExactlyInAnyOrderElementsOf(changed.map { it to "uncommitted-file" })
        changed.forEach { Files.delete(file(it)) }
        val accepted = install()
        assertThat(accepted.code).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(accepted.notes).containsExactly("$SKILL_DIR/committed.md" to "deleted-file")
        assertThat(file("docs/a.md")).exists()
    }

    @Test
    fun `reads the file behind a link that it writes through, and names that file`() {
        Files.createDirectories(file("shared"))
        link(".claude/skills", "../shared")
        installed()
        repository.write("shared/review-comments/SKILL.md", "# the skill of an earlier release\n")
        repository.write("docs/tests.toml", "# own\n")
        link(TEST_RULES, "../../../docs/tests.toml")
        repository.commit()
        repository.write("docs/tests.toml", "# own, edited\n")

        val refused = install()
        repository.write("docs/tests.toml", "# own\n")
        val accepted = install()

        assertThat(refused.code).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(refused.errors).containsExactly("docs/tests.toml" to "uncommitted-file")
        assertThat(accepted.code).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(accepted.notes)
            .containsExactlyInAnyOrder("$SKILL_DIR/SKILL.md" to "written-file", TEST_RULES to "written-file")
    }

    @ParameterizedTest
    @ValueSource(strings = ["no commit", "a HEAD that Git cannot read", "no repository"])
    fun `refuses each file with other content where Git gives no content of HEAD, and --force replaces it`(
        state: String
    ) {
        val root = if (state == "no repository") Files.createDirectories(work.resolve("folder")) else repository.root
        Files.writeString(root.resolve("code-slop.toml"), CONFIGURATION)
        val first = run("install-vendored-copy", root = root)
        if (state == "a HEAD that Git cannot read") {
            repository.commit()
            repository.write(".git/refs/heads/main", "${"1".repeat(HASH)}\n")
        }
        Files.writeString(root.resolve(TEST_RULES), "# edited\n")
        Files.writeString(root.resolve("$SKILL_DIR/my-notes.md"), "notes\n")

        val refused = run("install-vendored-copy", root = root)

        assertThat(listOf(first, refused).map { it.code })
            .containsExactly(CheckResult.EXIT_CLEAN, CheckResult.EXIT_FAILURE)
        assertThat(refused.errors).containsExactlyInAnyOrder(
            TEST_RULES to "uncommitted-file",
            "$SKILL_DIR/my-notes.md" to "uncommitted-file"
        )
        assertThat(listOf(TEST_RULES, "$SKILL_DIR/my-notes.md").map { Files.readString(root.resolve(it)) })
            .containsExactly("# edited\n", "notes\n")
        val forced = run("install-vendored-copy", "--force", root = root)
        assertThat(forced.code).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(forced.notes)
            .containsExactlyInAnyOrder("$SKILL_DIR/my-notes.md" to "deleted-file", TEST_RULES to "written-file")
    }

    @ParameterizedTest
    @CsvSource(
        "../outside, review-comments, , unsafe-path",
        "$DIR, review-nothing, , invalid-setting",
        "$DIR, review-comments, $DIR/hooks/own.sh, foreign-file"
    )
    fun `refuses an unsafe path, an invalid setting, and a foreign file also with --force`(
        pluginDir: String,
        skill: String,
        place: String?,
        kind: String
    ) {
        repository.write("code-slop.toml", configuration(pluginDir, skill))
        repository.write("$DIR/hooks/own.sh", "#!/bin/sh\n")

        val forced = install("--force")

        assertThat(forced.code).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(forced.errors).containsExactly(place to kind)
        assertThat(file("$DIR/hooks/own.sh")).exists()
        assertThat(Files.exists(file(SKILL_DIR), LinkOption.NOFOLLOW_LINKS)).isFalse()
    }

    @Test
    fun `check-vendored-copy takes no --force and reports an uncommitted file as an extra or a differing one`() {
        installed()
        repository.write(TEST_RULES, "# edited\n")
        repository.write("$SKILL_DIR/my-notes.md", "notes\n")

        val checked = run("check-vendored-copy")
        val forced = run("check-vendored-copy", "--force")

        assertThat(checked.code).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(checked.errors)
            .containsExactlyInAnyOrder(TEST_RULES to "differing-copy", "$SKILL_DIR/my-notes.md" to "extra-file")
        assertThat(forced.code).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(forced.errors).containsExactly("code-slop check-vendored-copy" to "unknown-option")
    }

    private companion object {
        const val DIR = InstallLayout.PLUGIN_DIR
        const val WRAPPER = InstallLayout.WRAPPER_SCRIPT
        const val TEST_RULES = "$DIR/rules/tests.toml"
        const val MARKDOWN_RULES = "$DIR/rules/markdown.toml"
        const val SKILL_DIR = "${InstallLayout.SKILLS}/review-comments"
        const val HASH = 40

        fun inSkill(name: String): String = "$SKILL_DIR/$name"

        fun configuration(
            pluginDir: String,
            skill: String
        ): String =
            "[install]\nplugin-dir = \"$pluginDir\"\nskills-dir = [\"${InstallLayout.SKILLS}\"]\n" +
                "skills = [\"$skill\"]\n"

        val CONFIGURATION = configuration(DIR, "review-comments")
    }
}

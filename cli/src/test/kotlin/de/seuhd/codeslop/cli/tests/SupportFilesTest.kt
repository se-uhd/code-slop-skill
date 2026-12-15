package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.util.BuildVersion
import de.seuhd.codeslop.cli.vendor.Vendor
import de.seuhd.codeslop.cli.vendored.Copies
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Files
import java.nio.file.Path

/**
 * A script without an extension in a test directory and a file that a test imports are support files of the tests, and
 * only some detectors read them.
 */
class SupportFilesTest {
    @TempDir
    lateinit var work: Path

    private fun repository(): Repository =
        Repository(work).apply {
            write("tests/nas-acme/iptables", $$"#!/usr/bin/env bash\ntarget=${*: -1}\nsleep 1\n")
            write("tests/nas-acme/notes", $$"target=${*: -1}\n")
            write("tests/nas-acme/helper.sh", $$"#!/usr/bin/env bash\ntarget=${*: -1}\n")
            write("tests/nas-acme/fake.py", $$"#!/usr/bin/env python3\nprint('${*: -1}')\n")
            write("bin/iptables", $$"#!/usr/bin/env bash\ntarget=${*: -1}\n")
            write("tests/a.bats", $$"@test \"x\" {\n  run iptables\n  [ \"$status\" -eq 0 ]\n}\n")
        }

    @Test
    fun `reads a stub script with a shebang in a directory of the tests only with the detectors of support files`() {
        val result = Scanner(repository().root, Config.EMPTY).scan(null)

        assertThat(result.candidates.map { "${it.path}:${it.line} ${it.rule}" })
            .containsExactly("tests/nas-acme/iptables:2 double-reads-arguments-by-position")
        assertThat(result.errors).isEmpty()
    }

    @Test
    fun `leaves out a named file in the language of a test that no test loads`() {
        val root =
            repository()
                .apply {
                    write("tests/orphan.bash", "wait_for_it() {\n  sleep 2\n  date +%s\n}\n")
                    write("test/fixtures/server.ts", "export function wait() {\n  setTimeout(() => {}, 1000);\n}\n")
                }.root
        val paths = listOf("tests/orphan.bash", "test/fixtures/server.ts")
        val scanner = Scanner(root, Config.EMPTY)

        val result = scanner.scan(paths, Baseline(emptyMap()))

        assertThat(scanner.files.scanned(paths)).isEmpty()
        assertThat(listOf(result.errors, result.tolerated, result.candidates, result.reported).flatten()).isEmpty()
    }

    @Test
    fun `reads a stub script once and a sourced script as a loaded file, as for load_script of seuhd-infra`() {
        val loader = $$"load_script() {\n  source \"$REPO_DIR/$1\"\n}\n@test \"y\" {\n  load_script x\n}\n"
        val root = repository().apply { write("tests/b.bats", loader) }.root

        val result = Scanner(root, Config.EMPTY).scan(null)

        assertThat(result.candidates.map { "${it.path}:${it.line} ${it.rule}" }).containsExactlyInAnyOrder(
            "tests/nas-acme/helper.sh:2 double-reads-arguments-by-position",
            "tests/nas-acme/iptables:2 double-reads-arguments-by-position"
        )
    }

    @Test
    fun `leaves out the scripts of the directories of tools that an expansion in a source path matches`() {
        val loader = $$"load_script() {\n  source \"$REPO_DIR/$1\"\n}\n@test \"y\" {\n  load_script x\n}\n"
        val root =
            repository()
                .apply {
                    write("tests/b.bats", loader)
                    write(".claude/hooks/tool.sh", $$"#!/usr/bin/env bash\ntarget=${*: -1}\n")
                    write(".github/actions/e2e/setup.sh", $$"#!/usr/bin/env bash\ntarget=${*: -1}\n")
                }.root

        val result = Scanner(root, Config.EMPTY).scan(null)

        assertThat(result.candidates.map { it.path }).contains("tests/nas-acme/helper.sh")
        assertThat(result.candidates.map { it.path })
            .doesNotContain(".claude/hooks/tool.sh", ".github/actions/e2e/setup.sh")
    }

    @Test
    fun `leaves out a loaded file that an entry of exclude names, and still counts the checks of its functions`() {
        val helper =
            $$"assert_output() {\n  local expected=$(printf '%s' \"$1\")\n  [ \"$output\" = \"$expected\" ]\n}\n"
        val test =
            "setup() {\n  load 'test_helper/bats-assert/load'\n}\n@test \"x\" {\n  run echo hi\n  assert_output hi\n}\n"
        val root =
            Repository(work)
                .apply {
                    write("test/test_helper/bats-assert/load.bash", helper)
                    write("test/a.bats", test)
                }.root
        val exclude = "[tests]\nexclude = [{ path = \"test/test_helper/**\", reason = \"a copy of bats-assert\" }]\n"

        val result = Scanner(root, Config(Toml.parse(exclude))).scan(null)

        assertThat(result.errors).isEmpty()
    }

    @Test
    fun `counts the check of a helper that a loaded helper sources from the directory of the test`() {
        val repository =
            Repository(work).apply {
                write("tests/.unit/a.bats", "load ../helpers/common\n\n@test \"x\" {\n  run true\n  failed\n}\n")
                write("tests/helpers/common.bash", $$"source \"$BATS_TEST_DIRNAME/asserts.bash\"\n")
                write("tests/.unit/asserts.bash", $$"failed() {\n  [ \"$status\" -ne 0 ]\n}\n")
                write("tests/helpers/asserts.bash", "failed() {\n  :\n}\n")
            }

        val result = Scanner(repository.root, Config.EMPTY).scan(null)

        assertThat(result.errors).isEmpty()
    }

    private fun vendored(test: String): Repository =
        Repository(work).apply {
            Vendor(root, Config.EMPTY, version = BuildVersion.CURRENT).write()
            write(".claude/hooks/guard.sh", MASKED)
            write("tests/hooks.bats", $$"load_hook() {\n  source \"$REPO_DIR/.claude/hooks/$1\"\n}\n$${test}")
        }

    @Test
    fun `leaves out the copies of vendor that a test sources, and reads a script of the repository beside them`() {
        val root = vendored(LOAD_HOOKS).root

        val result = Scanner(root, Config.EMPTY).scan(null)

        assertThat(result.errors.map { "${it.path} ${it.rule}" })
            .containsExactly(".claude/hooks/guard.sh ignored-check-status")
    }

    @Test
    fun `reads a helper that a line of the manifest names, since vendor does not write it`() {
        val repository = vendored(LOAD_HOOKS)
        val manifest = repository.root.resolve(".claude/code-slop/vendor.tsv")
        val line = "${Copies.sha256(MASKED)}\t.claude/hooks/guard.sh\n"
        repository.write(".claude/code-slop/vendor.tsv", Files.readString(manifest) + line)

        val result = Scanner(repository.root, Config.EMPTY).scan(null)

        assertThat(result.errors.map { "${it.path} ${it.rule}" })
            .containsExactly(".claude/hooks/guard.sh ignored-check-status")
    }

    @ParameterizedTest
    @ValueSource(strings = ["registrations = \"claude\"", "skills-dir = \"/opt/skills\"", "skills-dir = \"\""])
    fun `reads every loaded file with a table vendor that vendor refuses, and does not take a file as a copy`(
        entry: String
    ) {
        val root = vendored(LOAD_HOOKS).root
        val refused = Config(Toml.parse("[vendor]\n$entry\n"))

        val result = Scanner(root, refused).scan(null)

        assertThat(result.errors.map { it.path }).contains(".claude/hooks/code-slop-hook.sh", ".claude/hooks/guard.sh")
    }

    @Test
    fun `reads the helper that a test in a directory of tools sources from the directory of the test`() {
        val test =
            $$"setup() {\n  source \"$BATS_TEST_DIRNAME/helper.bash\"\n}\n\n" +
                "@test \"x\" {\n  run ../guard.sh\n  blocked\n}\n"
        val root =
            Repository(work)
                .apply {
                    write(".claude/hooks/tests/guard.bats", test)
                    write(".claude/hooks/tests/helper.bash", $$"blocked() {\n  [ \"$status\" -eq 2 ]\n}\n")
                }.root

        val result = Scanner(root, Config.EMPTY).scan(null)

        assertThat(result.errors).isEmpty()
    }

    @Test
    fun `reads the checks of a file that a loaded helper sources from the directory of the test`() {
        val test = "setup() {\n  load helpers/common\n}\n\n@test \"x\" {\n  run false\n  failed\n}\n"
        val root =
            Repository(work)
                .apply {
                    write("tests/a.bats", test)
                    write("tests/helpers/common.bash", $$"source \"$BATS_TEST_DIRNAME/asserts.bash\"\n")
                    write("tests/asserts.bash", $$"failed() {\n  [ \"$status\" -eq 1 ]\n}\n")
                }.root

        val result = Scanner(root, Config.EMPTY).scan(null)

        assertThat(result.errors).isEmpty()
    }

    @Test
    fun `reads a fake of a directory of tools that a test imports by its path, and not a generated file`() {
        val root =
            Repository(work)
                .apply {
                    write(
                        "test/a.test.ts",
                        "import { fake } from '../.cursor/fake-server.ts'\nimport { gen } from '../dist/fake.js'\n"
                    )
                    write(".cursor/fake-server.ts", "export const fake = (args: string[]) => args[3]\n")
                    write("dist/fake.js", "export const gen = (args: string[]) => args[3]\n")
                }.root

        val result = Scanner(root, Config.EMPTY).scan(null)

        assertThat(result.candidates.map { "${it.path}:${it.line} ${it.rule}" })
            .containsExactly(".cursor/fake-server.ts:1 double-reads-arguments-by-position")
    }

    @Test
    fun `reads a file that two tests import once as a support file, and leaves out a generated one`() {
        val root =
            Repository(work)
                .apply {
                    write("test/a.test.ts", "import { fake } from './fake.ts'\nimport { gen } from './gen.ts'\n")
                    write("test/b.test.ts", "import { fake } from './fake'\n")
                    write("test/fake.ts", "export const fake = (args: string[]) => args[3]\nawait sleep(10)\n")
                    write("test/gen.ts", "// @generated\nexport const gen = (args: string[]) => args[3]\n")
                }.root

        val result = Scanner(root, Config.EMPTY).scan(null)

        assertThat(result.candidates.map { "${it.path}:${it.line} ${it.rule}" })
            .containsExactly("test/fake.ts:1 double-reads-arguments-by-position")
        assertThat(result.errors).isEmpty()
    }

    @Test
    fun `reads a helper that a bats test loads as a support file, and not a production library that it sources`() {
        val root =
            Repository(work)
                .apply {
                    val setup = "setup() {\n  load helper\n  source lib/common.sh\n}\n"
                    write("tests/a.bats", "$setup@test \"x\" {\n  true\n}\n")
                    write("tests/helper.bash", $$"stub() {\n  target=${*: -1}\n}\n")
                    write("lib/common.sh", $$"last() {\n  target=${*: -1}\n}\n")
                }.root

        val result = Scanner(root, Config.EMPTY).scan(listOf("tests/a.bats"))

        assertThat(result.candidates.map { "${it.path}:${it.line} ${it.rule}" })
            .containsExactly("tests/helper.bash:2 double-reads-arguments-by-position")
    }

    @Test
    fun `reads a loaded helper with the Bash of the tests that load it, also when a command names only the helper`() {
        val agent = "tests/mac-agent.bats"
        val root =
            Repository(work)
                .apply {
                    write(agent, "setup() {\n  load helper\n}\n@test \"x\" {\n  in_test_container\n}\n")
                    write("tests/other.bats", "@test \"y\" {\n  true\n}\n")
                    write("tests/helper.bash", "in_test_container() {\n  [[ -f /.dockerenv ]]\n  true\n}\n")
                }.root
        val bash = Config(Toml.parse("[tests.bats.bash-files]\n\"$agent\" = \"3.2\"\n"))

        val named = Scanner(root, bash).scan(listOf("tests/helper.bash")).errors
        val full = Scanner(root, bash).scan(null).errors
        val newer = Scanner(root, Config.EMPTY).scan(null).errors

        assertThat(named.map { "${it.path}:${it.line} ${it.rule}" })
            .containsExactly("tests/helper.bash:2 ignored-check-status")
        assertThat(full.map { it.path }).containsExactly("tests/helper.bash")
        assertThat(newer).isEmpty()
        assertThat(Scanner(root, bash).files.scanned(null))
            .containsExactlyInAnyOrder(agent, "tests/other.bats", "tests/helper.bash")
        assertThat(Scanner(root, bash).files.scanned(listOf("tests/helper.bash", "README.md")))
            .containsExactly("tests/helper.bash")
    }

    @Test
    fun `reads a support file that a caller names, and leaves out one that the configuration excludes`() {
        val root = repository().root
        val exclude = "[tests]\nexclude = [{ path = \"tests/nas-acme/**\", reason = \"the stubs of acme\" }]\n"
        val excluded = Config(Toml.parse(exclude))

        assertThat(Scanner(root, Config.EMPTY).scan(listOf("tests/nas-acme/iptables")).candidates).hasSize(1)
        assertThat(Scanner(root, excluded).scan(null).candidates).isEmpty()
    }

    private companion object {
        const val MASKED = "check() {\n  local out=$(true)\n}\n"
        const val LOAD_HOOKS =
            "@test \"x\" {\n  load_hook code-slop-hook.sh\n  load_hook code-slop.sh\n  load_hook guard.sh\n" +
                $$"  run true\n  [ \"$status\" -eq 0 ]\n}\n"
    }
}

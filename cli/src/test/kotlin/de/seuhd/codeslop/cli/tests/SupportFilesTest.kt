package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import de.seuhd.codeslop.cli.support.InstallLayout
import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.util.BuildVersion
import de.seuhd.codeslop.cli.vendored.VendoredCopy
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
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
            write("tests/nas-acme/iptables", STUB)
            write("tests/nas-acme/notes", $$"target=${*: -1}\n")
            write("tests/nas-acme/helper.sh", $$"#!/usr/bin/env bash\ntarget=${*: -1}\n")
            write("tests/nas-acme/fake.py", $$"#!/usr/bin/env python3\nprint('${*: -1}')\n")
            write("bin/iptables", $$"#!/usr/bin/env bash\ntarget=${*: -1}\n")
            write("tests/a.bats", $$"@test \"x\" {\n  run iptables\n  [ \"$status\" -eq 0 ]\n}\n")
        }

    @Test
    fun `reads a stub script with a shebang in a directory of the tests only with the detectors of support files`() {
        val result = Scanner(repository().root, InstallLayout.config()).scan(null)

        assertThat(result.candidates.map { "${it.path}:${it.line} ${it.rule}" })
            .containsExactly("tests/nas-acme/iptables:2 fragile-test")
        assertThat(result.errors).isEmpty()
    }

    @ParameterizedTest
    @ValueSource(strings = ["spec", "specs"])
    fun `reads a stub script with a shebang below spec or specs as one below tests`(directory: String) {
        val root = repository().apply { write("$directory/nas-acme/iptables", STUB) }.root

        val result = Scanner(root, InstallLayout.config()).scan(null)

        val issues = result.candidates.groupBy({ it.path }, { it.line to it.rule })

        assertThat(issues["$directory/nas-acme/iptables"]).isNotEmpty.isEqualTo(issues["tests/nas-acme/iptables"])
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
        val scanner = Scanner(root, InstallLayout.config())

        val result = scanner.scan(paths, Baseline(emptyMap()))

        assertThat(scanner.files.scanned(paths)).isEmpty()
        assertThat(listOf(result.errors, result.tolerated, result.candidates, result.reported).flatten()).isEmpty()
    }

    @Test
    fun `reads a stub script once and a sourced script as a loaded file, as for load_script of seuhd-infra`() {
        val loader = $$"load_script() {\n  source \"$REPO_DIR/$1\"\n}\n@test \"y\" {\n  load_script x\n}\n"
        val root = repository().apply { write("tests/b.bats", loader) }.root

        val result = Scanner(root, InstallLayout.config()).scan(null)

        assertThat(result.candidates.map { "${it.path}:${it.line} ${it.rule}" }).containsExactlyInAnyOrder(
            "tests/nas-acme/helper.sh:2 fragile-test",
            "tests/nas-acme/iptables:2 fragile-test"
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

        val result = Scanner(root, InstallLayout.config()).scan(null)

        assertThat(result.candidates.map { it.path }).contains("tests/nas-acme/helper.sh")
        assertThat(result.candidates.map { it.path })
            .doesNotContain(".claude/hooks/tool.sh", ".github/actions/e2e/setup.sh")
    }

    @Test
    fun `leaves out a loaded file that an entry of exclude names, and still counts the checks of its functions`() {
        val helper = LOST_CHECK + $$"has_output() {\n  [ \"$output\" = \"$1\" ]\n}\n"
        val test =
            "setup() {\n  load 'test_helper/bats-assert/load'\n}\n@test \"x\" {\n  run echo hi\n  has_output hi\n}\n"
        val root =
            Repository(work)
                .apply {
                    write("test/test_helper/bats-assert/load.bash", helper)
                    write("test/a.bats", test)
                }.root
        val exclude = "[tests]\nexclude = [{ path = \"test/test_helper/**\", reason = \"a copy of bats-assert\" }]\n"

        val read = Scanner(root, Config.EMPTY).scan(null)
        val excluded = Scanner(root, Config(Toml.parse(exclude))).scan(null)

        assertThat(read.errors.map { "${it.path}:${it.line} ${it.rule}" })
            .containsExactly("test/test_helper/bats-assert/load.bash:2 neverfail-test")
        assertThat(excluded.errors).isEmpty()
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

        val result = Scanner(repository.root, InstallLayout.config()).scan(null)

        assertThat(result.errors).isEmpty()
    }

    private fun vendored(test: String): Repository =
        Repository(work).apply {
            VendoredCopy(root, InstallLayout.config(), version = BuildVersion.CURRENT).write()
            write(InstallLayout.WRAPPER_SCRIPT, LOST_CHECK)
            write(".claude/hooks/guard.sh", LOST_CHECK)
            write(
                "tests/hooks.bats",
                $$"load_copy() {\n  source \"$REPO_DIR/$$PLUGIN_HOOKS/$1\"\n}\n" +
                    $$"load_hook() {\n  source \"$REPO_DIR/.claude/hooks/$1\"\n}\n$${test}"
            )
        }

    @Test
    fun `leaves out the copies of install that a test sources, and reads a script of the repository beside them`() {
        val root = vendored(LOAD_HOOKS).root

        val result = Scanner(root, InstallLayout.config()).scan(null)

        assertThat(result.errors.map { "${it.path} ${it.rule}" })
            .containsExactly(".claude/hooks/guard.sh neverfail-test")
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "skills-dir = [\".claude/skills\"]",
            "plugin-dir = \"/opt/code-slop\"",
            "plugin-dir = \"\"",
            "plugin-dir = \".claude/code-slop\""
        ]
    )
    fun `reads every loaded file with a table install that install refuses, and does not take a file as a copy`(
        entry: String
    ) {
        val root = vendored(LOAD_HOOKS).root
        val refused = Config(Toml.parse("[install]\n$entry\n"))

        val result = Scanner(root, refused).scan(null)

        assertThat(result.errors.map { it.path }).contains(InstallLayout.WRAPPER_SCRIPT, ".claude/hooks/guard.sh")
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

        val result = Scanner(root, InstallLayout.config()).scan(null)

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

        val result = Scanner(root, InstallLayout.config()).scan(null)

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

        val result = Scanner(root, InstallLayout.config()).scan(null)

        assertThat(result.candidates.map { "${it.path}:${it.line} ${it.rule}" })
            .containsExactly(".cursor/fake-server.ts:1 fragile-test")
    }

    @Test
    fun `reads a file that two tests import once as a support file, also a generated one`() {
        val root =
            Repository(work)
                .apply {
                    write("test/a.test.ts", "import { fake } from './fake.ts'\nimport { gen } from './gen.ts'\n")
                    write("test/b.test.ts", "import { fake } from './fake'\n")
                    write("test/fake.ts", "export const fake = (args: string[]) => args[3]\nawait sleep(10)\n")
                    write("test/gen.ts", "// @generated\nexport const gen = (args: string[]) => args[3]\n")
                }.root

        val result = Scanner(root, InstallLayout.config()).scan(null)

        assertThat(result.candidates.map { "${it.path}:${it.line} ${it.rule}" })
            .containsExactly("test/fake.ts:1 fragile-test", "test/gen.ts:2 fragile-test")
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

        val result = Scanner(root, InstallLayout.config()).scan(listOf("tests/a.bats"))

        assertThat(result.candidates.map { "${it.path}:${it.line} ${it.rule}" })
            .containsExactly("tests/helper.bash:2 fragile-test")
    }

    @Test
    fun `reads the files that a shared helper loads from the folder of each test`() {
        val repository = Repository(work)
        for ([path, check] in listOf("one" to "true", "two" to $$"[ \"$status\" -eq 0 ]")) {
            repository.write("tests/$path/a.bats", "load ../shared/h\n@test \"a\" {\n  run a\n  check_ok\n}\n")
            repository.write("tests/$path/checks.bash", "check_ok() {\n  $check\n}\n")
        }
        repository.write("tests/shared/h.bash", "load checks\n")

        val errors = Scanner(repository.root, Config.EMPTY).scan(null).errors

        assertThat(errors.map { "${it.path}:${it.line} ${it.rule}" })
            .containsExactly("tests/one/a.bats:3 neverfail-test")
    }

    @ParameterizedTest
    @ValueSource(strings = ["build", "vendor", "venv"])
    fun `reads a loaded helper in a folder that only another language declares as generated`(folder: String) {
        val repository = Repository(work)
        repository.write("$folder/tests/a.bats", "load helper\n\n@test \"t\" {\n    [ -f x ]\n}\n")
        repository.write("$folder/tests/helper.bash", "BATS_TEST_RETRIES=2\n")

        val errors = Scanner(repository.root, Config.EMPTY).scan(null).errors

        assertThat(errors.map { "${it.path}:${it.line} ${it.rule}" })
            .containsExactly("$folder/tests/helper.bash:1 flaky-test")
    }

    @Test
    fun `reports a retry in a helper that a bats test loads, but not a sleep or a read of the clock there`() {
        val root =
            Repository(work)
                .apply {
                    write("tests/a.bats", "setup() {\n  load helper\n}\n@test \"x\" {\n  run deploy\n}\n")
                    write("tests/helper.bash", "BATS_TEST_RETRIES=2\nwait_up() {\n  sleep 2\n  date +%s\n}\n")
                }.root

        val result = Scanner(root, InstallLayout.config()).scan(listOf("tests/a.bats"))
        val helper = (result.errors + result.candidates).filter { it.path == "tests/helper.bash" }

        assertThat(helper.map { it.rule to it.line }).containsExactly("flaky-test" to 1)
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
        val newer = Scanner(root, InstallLayout.config()).scan(null).errors

        assertThat(named.map { "${it.path}:${it.line} ${it.rule}" })
            .containsExactly("tests/helper.bash:2 neverfail-test")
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

        val named = Scanner(root, InstallLayout.config()).scan(listOf("tests/nas-acme/iptables")).candidates

        assertThat(named.map { "${it.path}:${it.line} ${it.rule}" })
            .containsExactly("tests/nas-acme/iptables:2 fragile-test")
        assertThat(Scanner(root, excluded).scan(null).candidates).isEmpty()
    }

    private companion object {
        const val PLUGIN_HOOKS = "${InstallLayout.PLUGIN_DIR}/hooks"
        const val LOST_CHECK = "check() {\n  [ -f a ] && [ -f b ]\n  echo done\n}\n"
        const val LOAD_HOOKS =
            "@test \"x\" {\n  load_copy run-code-slop.sh\n  load_hook guard.sh\n" +
                $$"  run true\n  [ \"$status\" -eq 0 ]\n}\n"
        const val STUB = $$"#!/usr/bin/env bash\ntarget=${*: -1}\nsleep 1\n"
    }
}

package de.seuhd.codeslop.cli.lang

import de.seuhd.codeslop.cli.lang.shell.ShellLanguage
import de.seuhd.codeslop.cli.lang.shell.ShellStart
import de.seuhd.codeslop.cli.lang.shell.shellWord
import de.seuhd.codeslop.cli.support.HANG_SECONDS
import de.seuhd.codeslop.cli.support.withCpuTime
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.time.Duration

/** The files with functions that a file can call, as each language adapter names them, matched against a few paths. */
class LoadsTest {
    private fun loaded(
        path: String,
        text: String,
        paths: List<String>,
        test: String = path
    ): List<String> {
        val file = SourceFile(path, Languages.of(path) { text }!!, text)
        val patterns = file.language.loads(file, LoadPaths.directory(test))
        return paths.filter { candidate -> patterns.any { it.matches(candidate) } }
    }

    @Test
    fun `loads the path after the end of the options of source or a dot`() {
        val text = $$"source -- \"$BATS_TEST_DIRNAME/lib.sh\"\n. -- tests/env.sh\n@test \"t\" { :; }\n"

        assertThat(loaded("tests/t.bats", text, listOf("tests/lib.sh", "tests/env.sh", "--")))
            .containsExactly("tests/lib.sh", "tests/env.sh")
    }

    @Test
    fun `resolves a relative path within the root and leaves out one that leads out of it`() {
        assertThat(LoadPaths.resolve("tests/unit", "../helpers/./common.bash")).isEqualTo("tests/helpers/common.bash")
        assertThat(LoadPaths.resolve("", "helper.bash")).isEqualTo("helper.bash")
        assertThat(LoadPaths.resolve("tests", "../../outside.bash")).isNull()
        assertThat(LoadPaths.directory("helper.bash")).isEmpty()
    }

    @Test
    fun `loads the files of load, source, a dot, and bats_load_library in bats`() {
        val text =
            $$"""
            setup() {
                load helper
                load "${BATS_TEST_DIRNAME}/../lib/stubs"
                source "$BATS_TEST_DIRNAME/fixtures.bash"
                . tests/env.sh
                source "$REPO_DIR/lib/common.sh"
                bats_load_library bats-assert
                source "$(dirname "$0")/dynamic.bash"
                source /etc/profile
                load ../../outside
            }
            """.trimIndent()
        val paths =
            listOf(
                "tests/helper.bash",
                "tests/helper",
                "lib/stubs.bash",
                "tests/fixtures.bash",
                "tests/env.sh",
                "lib/common.sh",
                "vendor/bats-assert/load.bash",
                "tests/dynamic.bash",
                "tests/other.bash",
                "helper.bash",
                "outside.bash"
            )

        assertThat(loaded("tests/deploy.bats", text, paths)).containsExactly(
            "tests/helper.bash",
            "tests/helper",
            "lib/stubs.bash",
            "tests/fixtures.bash",
            "tests/env.sh",
            "lib/common.sh",
            "vendor/bats-assert/load.bash",
            "tests/dynamic.bash"
        )
    }

    @Test
    fun `loads a file with a quote of the other kind or an escaped quote in its name, as bash reads the word`() {
        val paths = listOf("tests/it's.bash", "tests/say \"hi\".bash", "tests/its.bash")

        assertThat(loaded("tests/a.bats", "load \"it's\"\n", paths)).containsExactly("tests/it's.bash")
        assertThat(loaded("tests/a.bats", "load 'say \"hi\"'\n", paths)).containsExactly("tests/say \"hi\".bash")
        assertThat(loaded("tests/a.bats", "load it\\'s\n", paths)).containsExactly("tests/it's.bash")
        assertThat(loaded("tests/a.bats", $$"source \"$BATS_TEST_DIRNAME/it's.bash\"\n", paths))
            .containsExactly("tests/it's.bash")
    }

    @Test
    fun `loads a file with an escaped blank in its name, and a path on the line after a backslash`() {
        val paths = listOf("tests/my helper.bash", "tests/helper.bash", "tests/lib.bash", "tests/other.bash")
        val continued = $$"load \\\n  helper\nsource \\\n  \"$BATS_TEST_DIRNAME/lib.bash\"\n"

        assertThat(loaded("tests/a.bats", "load my\\ helper\n", paths)).containsExactly("tests/my helper.bash")
        assertThat(loaded("tests/a.bats", continued, paths)).containsExactly("tests/helper.bash", "tests/lib.bash")
        assertThat(loaded("tests/a.bats", "load \\\n  helper", paths)).containsExactly("tests/helper.bash")
    }

    @Test
    fun `reads an empty folder of a path in any directory as none`() {
        val paths = listOf("lib/x.sh", "x.sh")

        assertThat(loaded("tests/a.bats", "source lib//x.sh\n", paths)).containsExactly("lib/x.sh")
        assertThat(loaded("tests/a.bats", $$"source \"$ROOT/lib/\"/x.sh\n", paths)).containsExactly("lib/x.sh")
    }

    @Test
    fun `reads the path of source as the shell file spells it, with its quotes`() {
        val quoted = ShellLanguage.sourcePattern(shellWord($$"\"$BATS_TEST_DIRNAME\"/lib.sh"), "tests/mac", "tests/mac")
        val library = ShellLanguage.sourcePattern(shellWord($$"\"$ROOT/lib\""), "tests", "tests", "/report.jq")
        val paths = listOf("tests/mac/lib.sh", "tests/linux/lib.sh", "lib/report.jq", "other/report.jq")

        assertThat(paths.filter { quoted?.matches(it) == true }).containsExactly("tests/mac/lib.sh")
        assertThat(paths.filter { library?.matches(it) == true }).containsExactly("lib/report.jq")
    }

    @Test
    fun `loads the path of source in any directory, with an expansion as any name`() {
        val paths = listOf("mac/agent.sh", "tests/mac/agent.sh", "lib/common.sh", "mac/sub/x.sh")

        assertThat(loaded("tests/a.bats", $$"source \"$ROOT/mac/$1\"\n", paths))
            .containsExactly("mac/agent.sh", "tests/mac/agent.sh")
        assertThat(loaded("tests/a.bats", $$"source \"$1\"\n", paths)).containsExactlyElementsOf(paths)
        assertThat(loaded("tests/a.bats", "source ../../lib/common.sh\n", paths)).containsExactly("lib/common.sh")
    }

    @Test
    fun `matches a directory of tools with an expansion only on the path of the loading file`() {
        val tools =
            listOf(".claude/hooks/run-code-slop.sh", ".github/actions/e2e/setup.sh", ".github/scripts/deploy.sh")
        val paths = listOf("tests/helper.sh", "lib/.cache/helper.sh", ".claude/hooks/tests/helper.bash") + tools

        assertThat(loaded("tests/a.bats", $$"source \"$REPO_DIR/$1\"\n", paths)).containsExactly("tests/helper.sh")
        assertThat(loaded("tests/a.bats", $$"source \"$ROOT/e2e/$1\"\n", paths)).isEmpty()
        assertThat(loaded("tests/a.bats", $$"source \"scripts/$1\"\n", paths)).isEmpty()
        assertThat(loaded("tests/a.bats", $$"source \"$ROOT/lib/$2/helper.sh\"\n", paths)).isEmpty()
        assertThat(loaded(".claude/hooks/tests/a.bats", $$"source \"$DIR/helper.bash\"\n", paths))
            .containsExactly(".claude/hooks/tests/helper.bash")
    }

    @Test
    fun `matches with an expansion each leading folder on the path of the loading file, and a named leading dot`() {
        val paths = listOf(".claude/hooks/helper.bash", "tests/.unit/helper.bash", ".env.prod.sh", "lib/helper.bash")

        assertThat(loaded(".claude/hooks/tests/a.bats", $$"source \"$DIR/../helper.bash\"\n", paths))
            .containsExactly(".claude/hooks/helper.bash", "lib/helper.bash")
        assertThat(loaded("tests/.unit/a.bats", $$"source \"$DIR/helper.bash\"\n", paths))
            .containsExactly("tests/.unit/helper.bash", "lib/helper.bash")
        assertThat(loaded("tests/a.bats", $$"source \"$ROOT/.env.$STAGE.sh\"\n", paths)).containsExactly(".env.prod.sh")
    }

    @Test
    fun `matches a file name with a leading dot through an expansion, but no such folder off the path`() {
        val paths = listOf("mac/.agent.sh", "tests/.asserts.bash", ".env.prod.sh", "lib/.defaults.sh")
        val tools = listOf(".claude/hooks/a.sh")

        assertThat(loaded("tests/mac-agent.bats", $$"source \"$SOURCE_DIR/mac/$1\"\n", paths + tools))
            .containsExactly("mac/.agent.sh")
        assertThat(loaded("tests/a.bats", $$"source \"$BATS_TEST_DIRNAME/$1\"\n", paths + tools))
            .contains("tests/.asserts.bash")
            .doesNotContainAnyElementsOf(tools)
        assertThat(loaded("tests/a.bats", $$"source \"$1\"\n", paths + tools)).containsExactlyElementsOf(paths)
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            $$"\"${BASH_SOURCE%/*}/lib.sh\"",
            $$"\"${BASH_SOURCE[0]%/*}/lib.sh\"",
            $$"\"${0%/*}/lib.sh\"",
            $$"\"$(cd \"$(dirname \"$0\")\" && pwd)/lib.sh\"",
            $$"\"$(dirname \"$(realpath \"$0\")\")/lib.sh\"",
            $$"\"`dirname $0`/lib.sh\""
        ]
    )
    fun `holds an expansion with a slash or a nested substitution as one name`(word: String) {
        val paths = listOf("tests/lib.sh", "mac/agent.sh", ".claude/hooks/lib.sh")

        assertThat(loaded("tests/a.bats", "source $word\n", paths)).containsExactly("tests/lib.sh")
    }

    @Test
    fun `resolves load in a loaded helper from the directory of the test, as bats does`() {
        val paths = listOf("tests/asserts.bash", "tests/helpers/asserts.bash")

        assertThat(loaded("tests/helpers/common.bash", "load asserts\n", paths, test = "tests/a.bats"))
            .containsExactly("tests/asserts.bash")
        assertThat(loaded("tests/helpers/common.bash", "load asserts\n", paths))
            .containsExactly("tests/helpers/asserts.bash")
    }

    @Test
    fun `resolves the directory of the test in a source path relative to that directory only`() {
        val paths = listOf("tests/mac/helper.bash", "tests/linux/helper.bash", "tests/helper.bash", "x.sh")
        val helper = $$"source \"$BATS_TEST_DIRNAME/helper.bash\"\n"

        assertThat(loaded("tests/mac/a.bats", helper, paths)).containsExactly("tests/mac/helper.bash")
        assertThat(loaded("tests/helpers/common.bash", helper, paths, test = "tests/linux/a.bats"))
            .containsExactly("tests/linux/helper.bash")
        assertThat(loaded("tests/a.bats", $$"source \"$BATS_TEST_DIRNAME/../../x.sh\"\n", paths)).isEmpty()
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            $$"$BATS_TEST_DIRNAME",
            $$"${BATS_TEST_DIRNAME}",
            $$"${BATS_TEST_FILENAME%/*}",
            $$"$(dirname \"$BATS_TEST_FILENAME\")"
        ]
    )
    fun `resolves each form of the directory of the test in a source path from that directory`(prefix: String) {
        val paths = listOf("tests/mac/helper.bash", "tests/linux/helper.bash", "tests/helpers/helper.bash")
        val source = "source \"$prefix/helper.bash\"\n"

        assertThat(loaded("tests/mac/a.bats", source, paths)).containsExactly("tests/mac/helper.bash")
        assertThat(loaded("tests/helpers/common.bash", source, paths, test = "tests/linux/a.bats"))
            .containsExactly("tests/linux/helper.bash")
    }

    @Test
    fun `takes a variable that only starts with the name of the directory of the test as any directory`() {
        val paths = listOf("tests/mac/helper.bash", "tests/linux/helper.bash")

        assertThat(loaded("tests/mac/a.bats", $$"source \"$BATS_TEST_DIRNAME_X/helper.bash\"\n", paths))
            .containsExactlyInAnyOrderElementsOf(paths)
    }

    @ParameterizedTest
    @ValueSource(
        strings = [$$"$(cd \"$(dirname \"$BATS_TEST_FILENAME\")\" && pwd)", $$"$(realpath \"$BATS_TEST_DIRNAME\")"]
    )
    fun `takes a spelling of the directory of the test that the list does not hold as any directory`(prefix: String) {
        val paths = listOf("tests/mac/helper.bash", "tests/linux/helper.bash")

        assertThat(loaded("tests/mac/a.bats", "source \"$prefix/helper.bash\"\n", paths))
            .containsExactlyInAnyOrderElementsOf(paths)
    }

    @Test
    fun `resolves the directory of a test in the root, and a dot or a parent folder below it`() {
        val paths = listOf("helper.bash", "tests/helper.bash", "lib/helper.bash")

        assertThat(
            loaded("a.bats", $$"source \"$BATS_TEST_DIRNAME/helper.bash\"\n", paths)
        ).containsExactly("helper.bash")
        assertThat(loaded("tests/a.bats", $$"source \"$BATS_TEST_DIRNAME/./lib/../helper.bash\"\n", paths))
            .containsExactly("tests/helper.bash")
    }

    @Test
    fun `keeps the text between two expansions of a name`() {
        val paths = listOf("lib/a-mac-b.sh", "lib/a-b.sh", "lib/mac.sh")

        assertThat(
            loaded("tests/a.bats", $$"source \"$ROOT/lib/$A-mac-$B.sh\"\n", paths)
        ).containsExactly("lib/a-mac-b.sh")
    }

    @Test
    fun `matches a path without an expansion also in a folder with a leading dot`() {
        val paths = listOf(".tools/lib/x.sh", "lib/x.sh")

        assertThat(loaded("tests/a.bats", "source lib/x.sh\n", paths)).containsExactlyElementsOf(paths)
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            $$"${BASH_SOURCE%/*}/helper.bash",
            $$"${BASH_SOURCE[0]%/*}/helper.bash",
            $$"$(dirname \"${BASH_SOURCE[0]}\")/helper.bash"
        ]
    )
    fun `resolves the directory of the sourcing file in a source path relative to that directory only`(word: String) {
        val paths = listOf("tests/mac/helper.bash", "tests/linux/helper.bash", "tests/helper.bash")

        assertThat(loaded("tests/mac/common.bash", "source \"$word\"\n", paths, test = "tests/a.bats"))
            .containsExactly("tests/mac/helper.bash")
    }

    @ParameterizedTest
    @ValueSource(strings = [$$"${BASH_SOURCE%/*}.d/x.sh", $$"$(dirname \"${BASH_SOURCE[0]}\").d/x.sh"])
    fun `takes the directory of the sourcing file with a suffix as any directory`(word: String) {
        val paths = listOf("tests/h.d/x.sh", "tests/h/.d/x.sh")

        assertThat(loaded("tests/h/c.bash", "source \"$word\"\n", paths, test = "tests/a.bats"))
            .containsExactly("tests/h.d/x.sh")
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            $$"source $(dirname $0)/lib.sh",
            $$"source `dirname $0`/lib.sh",
            $$". $(dirname \"$BATS_TEST_FILENAME\")/lib.sh"
        ]
    )
    fun `reads an unquoted substitution with a blank as one word of the path, as the shell does`(line: String) {
        val paths = listOf("tests/lib.sh", "tests/fixtures/masked.sh", "mac/agent.sh")

        assertThat(loaded("tests/a.bats", "$line\n", paths)).containsExactly("tests/lib.sh")
    }

    @ParameterizedTest
    @ValueSource(strings = ["source $(dirname x", $$"source ${ROOT/lib.sh", "source `dirname x"])
    fun `does not read a path from a word with an expansion that does not close`(line: String) {
        assertThat(loaded("tests/a.bats", "$line\n", listOf("tests/lib.sh", "lib.sh", "x"))).isEmpty()
    }

    @Test
    fun `reads a run of adjacent expansions as one name, so that a leading run stands for any folders`() {
        val paths = listOf("lib.sh", "x/lib.sh", "x/y/lib.sh")

        assertThat(loaded("tests/a.bats", $$"source \"$ROOT$SUB/lib.sh\"\n", paths)).containsExactlyElementsOf(paths)
    }

    @Test
    @Timeout(value = HANG_SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    fun `matches a path with many adjacent or separated expansions in linear time`() {
        val adjacent = (1..ADJACENT).joinToString("") { $$"$V$$it" }
        val separated = (1..ADJACENT).joinToString("-") { $$"$V$$it" }
        val long = "lib/${"a".repeat(LONG_NAME)}"
        val dashed = "lib/${"a-".repeat(LONG_NAME)}b"

        val [found, work] =
            withCpuTime {
                loaded("tests/a.bats", $$"source \"$ROOT/lib/$${adjacent}.sh\"\n", listOf("$long.bash", "$long.sh")) +
                    loaded(
                        "tests/a.bats",
                        $$"source \"$ROOT/lib/$${separated}.sh\"\n",
                        listOf("$dashed.bash", "$dashed.sh")
                    )
            }

        assertThat(found).containsExactly("$long.sh", "$dashed.sh")
        assertThat(work).isLessThan(Duration.ofSeconds(LINEAR_SECONDS))
    }

    @Test
    @Timeout(value = HANG_SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    fun `does not give a pattern for a long line after a substitution that does not close, in linear time`() {
        val words = "a ".repeat(UNCLOSED_WORDS)

        val [found, work] = withCpuTime { loaded("tests/a.bats", $$"source $(dirname $$words\n", listOf("tests/a.sh")) }

        assertThat(found).isEmpty()
        assertThat(work).isLessThan(Duration.ofSeconds(LINEAR_SECONDS))
    }

    @Test
    fun `reads a path of source with a substitution that ends in an escaped backslash`() {
        val text = "source \"$(cygpath -u \"C:\\\\tools\\\\\")/lib.sh\"\n"

        assertThat(loaded("tests/a.bats", text, listOf("tests/lib.sh", "lib/lib.sh")))
            .containsExactly("tests/lib.sh", "lib/lib.sh")
    }

    @Test
    fun `joins a path over a backslash at the end of a line and drops each slash after the directory of the test`() {
        val paths = listOf("tests/helper.bash", "lib.sh", "opt/helper.bash", "tests/opt/helper.bash")

        assertThat(loaded("tests/a.bats", "load hel\\\nper\n", paths)).containsExactly("tests/helper.bash")
        assertThat(loaded("tests/a.bats", $$"source \"$BATS_TEST_DIRNAME\"/\\\n../lib.sh\n", paths))
            .containsExactly("lib.sh")
        assertThat(loaded("tests/a.bats", $$"load \"$BATS_TEST_DIRNAME//helper\"\n", paths))
            .containsExactly("tests/helper.bash")
        assertThat(loaded("tests/a.bats", "load //opt/helper\n", paths)).isEmpty()
    }

    @Test
    fun `reads a parent folder after an expansion with a slash`() {
        val paths = listOf("tests/lib.sh", "mac/agent.sh")

        assertThat(loaded("tests/a.bats", $$"source \"${BATS_TEST_FILENAME%/*}/../mac/agent.sh\"\n", paths))
            .containsExactly("mac/agent.sh")
    }

    @Test
    fun `matches a directory of tools that the path names, and the directory of the test with an expansion`() {
        val paths =
            listOf(".claude/hooks/run-code-slop.sh", "hooks/run-code-slop.sh", ".claude/hooks/tests/helper.bash")

        assertThat(loaded("tests/a.bats", "source hooks/run-code-slop.sh\n", paths))
            .containsExactly(".claude/hooks/run-code-slop.sh", "hooks/run-code-slop.sh")
        assertThat(loaded(".claude/hooks/tests/a.bats", $$"source \"$BATS_TEST_DIRNAME/helper.bash\"\n", paths))
            .containsExactly(".claude/hooks/tests/helper.bash")
        assertThat(loaded("tests/a.bats", $$"source \"${BATS_TEST_DIRNAME}/../hooks/run-code-slop.sh\"\n", paths))
            .containsExactly("hooks/run-code-slop.sh")
        assertThat(loaded("tests/a.bats", $$"source \"$REPO_DIR/.claude/hooks/$1\"\n", paths))
            .containsExactly(".claude/hooks/run-code-slop.sh")
        assertThat(loaded("tests/a.bats", $$"source \"$ROOT/.${STAGE}/env.sh\"\n", paths + ".prod/env.sh"))
            .containsExactly(".prod/env.sh")
    }

    @Test
    fun `loads the modules that a test of TypeScript imports by a relative path`() {
        val text = "import { fake } from './fake.js'\nimport { run } from '../support'\nimport x from 'vitest'\n"
        val paths = listOf("test/fake.ts", "support/index.ts", "test/other.ts", "vitest.ts")

        assertThat(loaded("test/a.test.ts", text, paths)).containsExactly("test/fake.ts", "support/index.ts")
    }

    @Test
    fun `loads nothing in a language whose code names a package or a type instead of a file`() {
        assertThat(loaded("pkg/a_test.go", "package pkg\n", listOf("pkg/helpers_test.go"))).isEmpty()
        assertThat(loaded("src/test/kotlin/a/CartTest.kt", "import a.b.check\n", listOf("src/test/kotlin/a/b/C.kt")))
            .isEmpty()
        assertThat(loaded("test_cart.py", "from .helpers import check\n", listOf("helpers.py"))).isEmpty()
    }

    @ParameterizedTest
    @ValueSource(strings = ["load ''", "source \"\"", ". ''", "load \"\" x"])
    fun `does not read a path from an empty word`(line: String) {
        assertThat(loaded("tests/a.bats", "$line\n", listOf("tests/a.bash", "a.bash", "tests/x.bash"))).isEmpty()
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "setup() { load helper; }",
            "setup () { load helper; }",
            "setup(){ load helper; }",
            "setup ( ) { load helper; }",
            "function setup () { load helper; }",
            "( load helper )",
            "@test \"x\" { load helper; }",
            "while true; do X=1 load helper; done",
            "if false; then :; elif load helper; then :; fi",
            "time -p load helper",
            "setup (){ load helper; }",
            "if true; then load helper; fi",
            "if false; then :; else load helper; fi",
            "(load helper)",
            "(cd tests; load helper)",
            "function setup { load helper; }",
            $$"load $(dirname $BATS_TEST_FILENAME)/helper",
            $$"load \"${BATS_TEST_DIRNAME}/helper\""
        ]
    )
    fun `resolves load behind a reserved word or the head of a function, and after an unquoted substitution`(
        line: String
    ) {
        val paths = listOf("tests/helper.bash", "helper.bash", "tests/mac/helper.bash")

        assertThat(loaded("tests/a.bats", "$line\n", paths)).containsExactly("tests/helper.bash")
    }

    @Test
    fun `resolves load from the directory of the sourcing file, with an expansion as any name`() {
        val absolute = listOf("abs/x.bash", "tests/abs/x.bash")
        val paths = listOf("tests/helpers/asserts.bash", "tests/asserts.bash", "tests/helpers/x.bash") + absolute
        val helper = $$"load \"${BASH_SOURCE%/*}/asserts\"\nload \"helpers/$1\"\nload /abs/x\n"

        assertThat(loaded("tests/helpers/common.bash", helper, paths, test = "tests/a.bats"))
            .containsExactly("tests/helpers/asserts.bash", "tests/helpers/x.bash")
    }

    @Test
    fun `does not match a folder with a leading dot through an expansion after the directory of the test`() {
        val paths = listOf("tests/x/lib.sh", "tests/.cache/lib.sh")

        assertThat(loaded("tests/a.bats", $$"source \"$BATS_TEST_DIRNAME/$SUB/lib.sh\"\n", paths))
            .containsExactly("tests/x/lib.sh")
    }

    @ParameterizedTest
    @ValueSource(strings = ["load '/usr/lib/bats-support/load'", $$"load \"$BATS_TEST_DIRNAME\"", "load ../../outside"])
    fun `does not load a file for a load of an absolute path, of the directory of the test, or out of the root`(
        line: String
    ) {
        val wrong = listOf("tests/usr/lib/bats-support/load.bash", "tests.bash", "outside.bash")
        val paths = listOf("tests/helper.bash", "lib/common.sh", "load.bash") + wrong

        assertThat(loaded("tests/a.bats", "$line\n", paths)).isEmpty()
    }

    @Test
    fun `takes a path that starts with another expansion as one in any folder, and a later one as any name`() {
        val paths = listOf("tests/helpers/x.bash", "other/helpers/x.bash")

        assertThat(loaded("tests/a.bats", $$"load \"helpers/$1\"\n", paths)).containsExactly("tests/helpers/x.bash")
        assertThat(loaded("tests/a.bats", $$"load \"$X/helpers/x\"\n", paths)).containsExactlyElementsOf(paths)
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            $$"${BATS_TEST_DIRNAME%/*}",
            $$"$(dirname $BATS_TEST_DIRNAME)",
            $$"${BATS_TEST_DIRNAME:-x}",
            $$"$BASH_SOURCE[0]",
            $$"$(dirname $BATS_TEST_FILENAME && pwd)",
            $$"$(cd $BATS_TEST_DIRNAME && pwd)"
        ]
    )
    fun `takes a spelling of a directory that the list does not hold as no start`(word: String) {
        assertThat(ShellStart.of(shellWord("$word/lib.sh"))).isNull()
    }

    @Test
    fun `reads a start in the directory of the sourcing file as no start in the directory of the test`() {
        assertThat(ShellStart.of(shellWord($$"${BASH_SOURCE%/*}/lib.sh"))?.test).isFalse()
        assertThat(ShellStart.of(shellWord($$"$(dirname ${BASH_SOURCE[0]})/lib.sh"))?.test).isFalse()
    }

    @Test
    fun `resolves load after the directory of the test in a helper from the directory of the test`() {
        val paths = listOf("tests/x.bash", "tests/helpers/x.bash")
        val helper = $$"load \"$BATS_TEST_DIRNAME/x\"\n"

        assertThat(loaded("tests/helpers/common.bash", helper, paths, test = "tests/a.bats"))
            .containsExactly("tests/x.bash")
    }

    @Test
    fun `does not load a file for an absolute path, the root, a folder, or a path that ends in a slash`() {
        val paths = listOf("tests/abs/x.bash", ".bash", "tests.bash", "tests/helpers.bash")
        val text = "load /abs/x\nload ..\nload .\nload helpers/\nload helpers/..\n"

        assertThat(loaded("tests/a.bats", text, paths)).isEmpty()
    }

    @Test
    fun `matches a load after an expansion in the folder with a leading dot of the loading file`() {
        val paths = listOf(".claude/hooks/tests/helper.bash", ".cache/helper.bash")

        assertThat(loaded(".claude/hooks/tests/a.bats", $$"load \"$X/helper\"\n", paths))
            .containsExactly(".claude/hooks/tests/helper.bash")
    }

    @Test
    fun `does not match through an expansion after the directory of the test a folder with a dot, also its own`() {
        val paths = listOf("tests/.unit/asserts.bash", "tests/other/asserts.bash", "tests/.other/asserts.bash")
        val word = $$"source \"$BATS_TEST_DIRNAME/../$X/asserts.bash\"\n"

        assertThat(loaded("tests/.unit/a.bats", word, paths)).containsExactly("tests/other/asserts.bash")
    }

    private companion object {
        const val LINEAR_SECONDS = 1L
        const val ADJACENT = 12
        const val LONG_NAME = 200
        const val UNCLOSED_WORDS = 30_000
    }
}

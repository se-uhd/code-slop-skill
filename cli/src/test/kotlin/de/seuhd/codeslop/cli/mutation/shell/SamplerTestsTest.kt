package de.seuhd.codeslop.cli.mutation.shell

import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/**
 * The test files that the shell sampler runs for a file, with real cases from seuhd-infra at 1181d5c: `load helper`,
 * `load_mac agent.sh`, `load_script libexec/mac-receive`, and `jq -L "$SOURCE_DIR/lib" 'include "mac-report"; ...'`.
 */
class SamplerTestsTest {
    private fun file(
        path: String,
        text: String
    ) = SourceFile(path, checkNotNull(Languages.of(path) { text }), text)

    private val files =
        listOf(
            file("lib/common.sh", "# shellcheck shell=bash\nlog() { echo \"$*\"; }\n"),
            file("lib/mac-report.jq", "def report: .;\n"),
            file("lib/mac-versions.jq", "include \"mac-report\";\ndef findings: report;\n"),
            file("mac/agent.sh", "#!/usr/bin/env bash\nsend() { jq -c . <<<\"$1\"; }\n"),
            file("libexec/mac-receive", $$"#!/usr/bin/env bash\njq -L \"$LIB_DIR\" 'include \"mac-report\"; report'\n"),
            file("bin/mac-check", "#!/usr/bin/env bash\njq 'import \"mac-versions\" as v; v::findings'\n"),
            file("tests/helper.bash", $$"REPO_DIR=..\nload_libs() { source \"$REPO_DIR/lib/common.sh\"; }\n"),
            file("tests/mac-agent.bats", "setup() { load helper; load_mac agent.sh; }\n@test \"a\" { :; }\n"),
            file("tests/mac-receive.bats", "setup() { load helper\n    load_script libexec/mac-receive; }\n"),
            file("tests/mac-check.bats", $$"# bin/mac-check and lib/mac-report.jq\nrun \"$REPO_DIR/bin/mac-check\"\n"),
            file(
                "tests/report.bats",
                $$"@test \"r\" {\n    jq -L \"$SOURCE_DIR/lib\" 'include \"mac-report\"; report' x\n}\n"
            )
        )

    private val tests = SamplerTests(files) { it.endsWith(".bats") }

    @Test
    fun `runs the tests that load a script by its path, by its name with an extension, or through a helper`() {
        assertThat(tests.of("mac/agent.sh")).containsExactly("tests/mac-agent.bats")
        assertThat(tests.of("libexec/mac-receive")).containsExactly("tests/mac-receive.bats")
        assertThat(tests.of("lib/common.sh")).containsExactly("tests/mac-agent.bats", "tests/mac-receive.bats")
    }

    @Test
    fun `runs the tests that include or import a jq module, also through a script or another module`() {
        assertThat(tests.of("lib/mac-report.jq"))
            .containsExactly("tests/mac-check.bats", "tests/mac-receive.bats", "tests/report.bats")
        assertThat(tests.of("lib/mac-versions.jq")).containsExactly("tests/mac-check.bats")
    }

    @Test
    fun `does not run a test for a file that no test loads, and does not read a path in a comment`() {
        assertThat(tests.of("tests/helper.bash")).containsExactly("tests/mac-agent.bats", "tests/mac-receive.bats")
        assertThat(tests.of("lib/none.sh")).isEmpty()
    }

    @Test
    fun `resolves load in a loaded helper from the directory of the test, as bats does`() {
        val nested =
            listOf(
                file("tests/helpers/common.bash", "load asserts\n"),
                file("tests/asserts.bash", "assert() { :; }\n"),
                file("tests/helpers/asserts.bash", "assert() { :; }\n"),
                file("tests/a.bats", "load helpers/common\n@test \"a\" { :; }\n"),
                file("tests/helpers/b.bats", "load common\n@test \"b\" { :; }\n")
            )
        val tests = SamplerTests(nested) { it.endsWith(".bats") }

        assertThat(tests.of("tests/asserts.bash")).containsExactly("tests/a.bats")
        assertThat(tests.of("tests/helpers/asserts.bash")).containsExactly("tests/helpers/b.bats")
    }

    @Test
    fun `runs the tests that load a helper after the directory of the test, as bats does`() {
        val files =
            listOf(
                file("src/lib.sh", "f() { :; }\n"),
                file("tests/test_helper.bash", $$"source \"$BATS_TEST_DIRNAME/../src/lib.sh\"\n"),
                file("tests/a.bats", $$"load \"$BATS_TEST_DIRNAME/test_helper\"\n@test \"a\" { :; }\n"),
                file("tests/b.bats", $$"load \"${BATS_TEST_FILENAME%/*}/test_helper\"\n@test \"b\" { :; }\n")
            )
        val tests = SamplerTests(files) { it.endsWith(".bats") }

        assertThat(tests.of("tests/test_helper.bash")).containsExactly("tests/a.bats", "tests/b.bats")
        assertThat(tests.of("src/lib.sh")).containsExactly("tests/a.bats", "tests/b.bats")
    }

    @Test
    fun `runs a test that loads a helper after an unquoted substitution, and none that names load as a word`() {
        val sampled =
            SamplerTests(
                listOf(
                    file("tests/test_helper.bash", "checked() { :; }\n"),
                    file("tests/a.bats", $$"setup() {\n    load $(dirname \"$BATS_TEST_FILENAME\")/test_helper\n}\n"),
                    file("tests/b.bats", "@test \"b\" {\n    run tool load test_helper\n    run tool load ''\n}\n")
                )
            ) { it.endsWith(".bats") }

        assertThat(sampled.of("tests/test_helper.bash")).containsExactly("tests/a.bats")
    }

    @Test
    fun `runs the tests that source or run a script after a substitution, unquoted, quoted, or in backquotes`() {
        val dir = $$"$(dirname \"$BATS_TEST_FILENAME\")"
        val sampled =
            SamplerTests(
                listOf(
                    file("bin/lib.sh", "run() { :; }\n"),
                    file("tests/a.bats", "setup() { source $dir/../bin/lib.sh; }\n"),
                    file("tests/b.bats", $$"setup() { source `dirname \"$BATS_TEST_FILENAME\"`/../bin/lib.sh; }\n"),
                    file("tests/c.bats", "setup() { . \"$dir/../bin/lib.sh\"; }\n"),
                    file("tests/d.bats", "@test \"d\" {\n    run $dir/../bin/lib.sh --help\n}\n"),
                    file("tests/e.bats", "@test \"e\" {\n    echo \"$(date) lib.sh\"\n}\n"),
                    file("tests/f.bats", "@test \"f\" {\n    echo \"the flags of bin/lib.sh\"\n}\n")
                )
            ) { it.endsWith(".bats") }

        assertThat(
            sampled.of("bin/lib.sh")
        ).containsExactly("tests/a.bats", "tests/b.bats", "tests/c.bats", "tests/d.bats")
    }

    @Test
    fun `does not link a module that only a comment of a module or of a jq program includes`() {
        val commented =
            listOf(
                file("lib/report.jq", "def report: .;\n"),
                file("lib/old.jq", "# include \"report\";\ndef old: 1;\n"),
                file("tests/old.bats", "jq -L lib 'include \"old\"; old' x\n"),
                file("tests/inline.bats", "jq -L lib '# include \"report\"\n.' x\n")
            )

        assertThat(SamplerTests(commented) { it.endsWith(".bats") }.of("lib/report.jq")).isEmpty()
    }

    @Test
    fun `does not run a test with a load that names an absolute path or a path out of the root`() {
        val sampled =
            SamplerTests(
                listOf(
                    file("src/lib.sh", "f() { :; }\n"),
                    file("bin/tool", "#!/bin/sh\n:\n"),
                    file("tests/helper.bash", "g() { :; }\n"),
                    file("tests/a.bats", "load '/usr/lib/bats-support/load'\n@test \"a\" { :; }\n"),
                    file("tests/b.bats", $$"load \"$BATS_TEST_DIRNAME\"\n@test \"b\" { :; }\n"),
                    file("tests/c.bats", "load ../../outside\n@test \"c\" { :; }\n")
                )
            ) { it.endsWith(".bats") }

        assertThat(listOf("src/lib.sh", "bin/tool", "tests/helper.bash").flatMap(sampled::of)).isEmpty()
    }

    @Test
    fun `runs a test for the file of its source path, and by the name for another file of the same name`() {
        val sampled =
            SamplerTests(
                listOf(
                    file("tests/lib.sh", "f() { :; }\n"),
                    file("other/lib.sh", "f() { :; }\n"),
                    file("tests/a.bats", $$"source \"$BATS_TEST_DIRNAME/lib.sh\"\n@test \"a\" { f; }\n")
                )
            ) { it.endsWith(".bats") }

        assertThat(sampled.of("tests/lib.sh")).containsExactly("tests/a.bats")
        assertThat(sampled.of("other/lib.sh")).containsExactly("tests/a.bats")
    }

    @Test
    fun `runs the tests that load a helper behind each head of a function or by a pattern of the load`() {
        val sampled =
            SamplerTests(
                listOf(
                    file("tests/helper.bash", "g() { :; }\n"),
                    file("tests/helpers/x.bash", "x() { :; }\n"),
                    file("other/helpers/x.bash", "x() { :; }\n"),
                    file("tests/a.bats", "setup () { load helper; }\n"),
                    file("tests/b.bats", "setup(){ load helper; }\n"),
                    file("tests/c.bats", $$"setup() { load \"helpers/$1\"; }\n"),
                    file("tests/d.bats", $$"load \"$X/helpers/x\"\n")
                )
            ) { it.endsWith(".bats") }

        assertThat(sampled.of("tests/helper.bash")).containsExactly("tests/a.bats", "tests/b.bats")
        assertThat(sampled.of("tests/helpers/x.bash")).containsExactly("tests/c.bats", "tests/d.bats")
        assertThat(sampled.of("other/helpers/x.bash")).containsExactly("tests/d.bats")
    }

    @Test
    fun `runs the tests that source a script in a folder with a leading dot through an expansion`() {
        val sampled =
            SamplerTests(
                listOf(
                    file(".github/scripts/release.sh", "v() { :; }\n"),
                    file(
                        "tests/a.bats",
                        $$"setup() {\n    S=\"$BATS_TEST_DIRNAME/../.github/scripts\"\n" +
                            $$"    source \"$S/release.sh\"\n}\n"
                    ),
                    file("tests/b.bats", $$"setup() { . \"$HOOKS/release.sh\"; }\n")
                )
            ) { it.endsWith(".bats") }

        assertThat(sampled.of(".github/scripts/release.sh")).containsExactly("tests/a.bats", "tests/b.bats")
    }

    @Test
    fun `runs the tests that load a file in a substitution as the scanner reads the load`() {
        val sampled =
            SamplerTests(
                listOf(
                    file("lib.sh", "f() { :; }\n"),
                    file("tests/t.bats", $$"@test \"t\" {\n    out=$(source \"$BATS_TEST_DIRNAME/../lib.sh\"; f)\n}\n"),
                    file("tests/w.bats", "@test \"w\" {\n    [ \"$(. ./lib.sh && f)\" = 1 ]\n}\n")
                )
            ) { it.endsWith(".bats") }

        assertThat(sampled.of("lib.sh")).containsExactly("tests/t.bats", "tests/w.bats")
    }

    @Test
    fun `runs the tests that load a helper without an extension, as bats does`() {
        val sampled =
            SamplerTests(
                listOf(
                    file("tests/helper", "#!/usr/bin/env bash\ng() { :; }\n"),
                    file("tests/a.bats", "load helper\n@test \"a\" { :; }\n")
                )
            ) { it.endsWith(".bats") }

        assertThat(sampled.of("tests/helper")).containsExactly("tests/a.bats")
    }
}

package de.seuhd.codeslop.cli.mutation.shell

import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/**
 * The test files that the shell sampler runs for a file, with the real cases of seuhd-infra at 1181d5c: `load helper`,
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
    fun `runs no test for a file that no test loads, and reads no path in a comment`() {
        assertThat(tests.of("tests/helper.bash")).containsExactly("tests/mac-agent.bats", "tests/mac-receive.bats")
        assertThat(tests.of("lib/none.sh")).isEmpty()
    }

    @Test
    fun `links no module that only a comment of a module or of a jq program includes`() {
        val commented =
            listOf(
                file("lib/report.jq", "def report: .;\n"),
                file("lib/old.jq", "# include \"report\";\ndef old: 1;\n"),
                file("tests/old.bats", "jq -L lib 'include \"old\"; old' x\n"),
                file("tests/inline.bats", "jq -L lib '# include \"report\"\n.' x\n")
            )

        assertThat(SamplerTests(commented) { it.endsWith(".bats") }.of("lib/report.jq")).isEmpty()
    }
}

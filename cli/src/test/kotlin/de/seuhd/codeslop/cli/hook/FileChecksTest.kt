package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.support.InstallLayout
import de.seuhd.codeslop.cli.support.Repository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/**
 * `check-files` on the files of an edit: the checks for each kind of file, with the configuration of HEAD, on the lines
 * that differ from HEAD. Each test commits the configuration first and then writes the edited files, which are new.
 */
class FileChecksTest {
    @TempDir
    lateinit var work: Path

    private val repository by lazy { Repository(work.resolve("repo")) }
    private val sleepyTest = "src/test/kotlin/SleepyTest.kt"
    private val sleepy =
        "import org.junit.jupiter.api.Test\n\nclass SleepyTest {\n    @Test\n    fun x() {\n" +
            "        Thread.sleep(10)\n    }\n}\n"

    private fun configure(config: String) {
        repository.write("code-slop.toml", config)
        repository.commit()
    }

    private fun check(vararg paths: String): CheckResult =
        FileChecks(repository.root).check(paths.map { repository.root.resolve(it) }, null)

    private fun issues(vararg paths: String): String = check(*paths).issues.joinToString("\n")

    @Test
    fun `turns the test scan off with tests = false of the hook table`() {
        configure("[hook]\ntests = false\n")
        repository.write(sleepyTest, sleepy)

        assertThat(check(sleepyTest)).isEqualTo(CheckResult())
    }

    @Test
    fun `reads HEAD as it is and names each key of the tables of the scan that no reader takes`() {
        configure(
            "[tests.rules.order-dependent-tests]\nenabled = false\nreason = \"the tests share a database\"\n" +
                "[tests.searches]\ncalls = [\"verify_output\"]\nreason = \"verify_output asserts the output\"\n" +
                "[rules.neverfail-test]\nenable = false\n"
        )
        repository.write(sleepyTest, sleepy)

        val issues = check(sleepyTest).issues

        assertThat(issues.map { it.path to it.line }).containsExactly(
            sleepyTest to 6,
            "code-slop.toml" to null,
            "code-slop.toml" to null,
            "code-slop.toml" to null
        )
        assertThat(issues.drop(1)).satisfiesExactly(
            { assertThat(it.message).contains("[tests]", "rules") },
            { assertThat(it.message).contains("[tests]", "searches") },
            { assertThat(it.message).contains("[rules.neverfail-test]", "enable") }
        )
    }

    @Test
    fun `scans each edited test file, also one that Git ignores`() {
        configure("[tests]\n")
        repository.write(".gitignore", "generated/\n")
        repository.write(sleepyTest, sleepy)
        repository.write("generated/$sleepyTest", sleepy)

        val found = check(sleepyTest, "generated/$sleepyTest").issues

        assertThat(found.map { it.path to it.line })
            .containsExactlyInAnyOrder(sleepyTest to 6, "generated/$sleepyTest" to 6)
    }

    @Test
    fun `checks the comments of an edited file only in a language that the configuration names`() {
        val first = "scripts/a.sh"
        val script = "scripts/b.sh"
        repository.write("README.md", "x\n")
        repository.commit()
        repository.write(first, "#!/bin/sh\ntrue\n# A narrative comment.\ntrue\n")
        val unnamed = check(first)
        configure("[comments]\nlanguages = [\"shell\"]\n")
        repository.write(script, "#!/bin/sh\ntrue\n# A narrative comment.\ntrue\n")

        assertThat(unnamed).isEqualTo(CheckResult())
        assertThat(issues(script)).contains("$script:3:").contains("[comment-that-is-not-a-reference]")
    }

    @Test
    fun `takes a comment above a variable of an edited script as a doc comment, and one in a function as none`() {
        val script = "deploy.sh"
        configure("[comments]\nlanguages = [\"shell\"]\n")
        repository.write(
            script,
            "#!/usr/bin/env bash\nset -e\n# Root-owned and outside the repository.\n" +
                "ALLOWED_SIGNERS=/etc/seuhd-infra/allowed_signers\nverify() {\n    # Read the key.\n    key=1\n}\n"
        )

        val found = issues(script)

        assertThat(found).contains("$script:6:").doesNotContain("$script:3:")
        assertThat(found.lines().filter { "[comment-that-is-not-a-reference]" in it }).hasSize(1)
    }

    @Test
    fun `checks the comments of an edited Dockerfile and an edited file of TOML beside their doc comments`() {
        val dockerfile = "tests/Dockerfile"
        val toml = "mise.toml"
        configure("[comments]\nlanguages = [\"dockerfile\", \"toml\"]\n")
        repository.write(dockerfile, "# The image of the tests.\nFROM ubuntu:26.04\n# Install jq.\nRUN apt-get -y jq\n")
        repository.write(toml, "# The tools of the hooks.\n\n[tools]\njava = \"25\" # an exact version\n")

        assertThat(issues(dockerfile)).contains("$dockerfile:3:", "[comment-that-is-not-a-reference]").doesNotContain(
            "$dockerfile:1:"
        )
        assertThat(issues(toml)).contains("$toml:4:", "[comment-that-is-not-a-reference]").doesNotContain("$toml:1:")
    }

    @Test
    fun `reports a function without a doc comment in an edited library and not in an edited command`() {
        val library = "lib/common.sh"
        val command = "bin/notify"
        configure("[comments]\nlanguages = [\"shell\"]\n")
        repository.write(library, "# shellcheck shell=bash\n\n# Logs the message.\nlog() { :; }\nwarn() { :; }\n")
        repository.write(command, "#!/usr/bin/env bash\nmain() { :; }\nmain\n")

        assertThat(issues(library)).contains("$library:5:", "([comments] rules)").doesNotContain(":4:")
        assertThat(check(command)).isEqualTo(CheckResult())
    }

    @Test
    fun `leaves the comments of the copy of the wrapper script that install manages to the plugin`() {
        val copy = InstallLayout.WRAPPER_SCRIPT
        val own = "scripts/a.sh"
        configure("[comments]\nlanguages = [\"shell\"]\n[install]\n${InstallLayout.TOML}")
        repository.write(copy, "#!/bin/sh\ntrue\n# A narrative comment.\ntrue\n")
        repository.write(own, "#!/bin/sh\ntrue\n# A narrative comment.\ntrue\n")

        assertThat(check(copy)).isEqualTo(CheckResult())
        assertThat(issues(own)).contains("$own:3:", "[comment-that-is-not-a-reference]")
    }

    @Test
    fun `applies the comment rules to an edited script by its shebang`() {
        val script = "bin/notify"
        configure("[comments]\nlanguages = [\"shell\"]\n")
        repository.write(script, "#!/usr/bin/env bash\ntrue\n# The step reads the cache.\ntrue\n")
        repository.write("Makefile", "# The target reads the cache.\nall:\n\techo \"Built\"\n")

        val found = check(script)

        assertThat(found.exitCode).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(found.issues.joinToString("\n")).contains("$script:3:", "[comment-that-is-not-a-reference]")
        assertThat(check("Makefile")).isEqualTo(CheckResult())
    }

    @Test
    fun `blocks with a failure of the scan that names no file as a finding without a path, which prints it once`() {
        configure("[tests]\nheuristics = \"never\"\n")
        repository.write(sleepyTest, sleepy)

        val result = check(sleepyTest)

        val failure = result.issues.single { it.line == null }
        assertThat(result.exitCode).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(failure.path to failure.kind).isEqualTo("" to "invalid-setting")
        assertThat(failure.message).startsWith("[tests] heuristics")
        assertThat(result.failures).isEmpty()
    }

    @Test
    fun `reports a raise of the baseline in an edit of the baseline at once`() {
        val test = "src/test/kotlin/CartTest.kt"
        repository.write(test, "class CartTest\n")
        repository.write("code-slop-baseline.csv", "rule,file,count\nfixed-wait,$test,1\n")
        repository.commit()
        repository.write("code-slop-baseline.csv", "rule,file,count\nfixed-wait,$test,2\n")

        assertThat(issues("code-slop-baseline.csv")).contains("code-slop-baseline.csv: [raised-baseline-count]", test)
    }
}

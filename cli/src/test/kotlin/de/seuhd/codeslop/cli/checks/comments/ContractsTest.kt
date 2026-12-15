package de.seuhd.codeslop.cli.checks.comments

import de.seuhd.codeslop.cli.catalog.Profile
import de.seuhd.codeslop.cli.check.CheckRequest
import de.seuhd.codeslop.cli.check.CheckTarget
import de.seuhd.codeslop.cli.check.ExemptionComment
import de.seuhd.codeslop.cli.checks.CommentCheck
import de.seuhd.codeslop.cli.checks.testing.GitRepository
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Path

/** `contract-has-doc-comment` reports the functions of a shell library that have no doc comment. */
class ContractsTest {
    @TempDir
    private lateinit var dir: Path

    private val exemptionComment = ExemptionComment(emptyList(), setOf("contract-has-doc-comment"))

    private fun undocumented(
        path: String,
        text: String,
        language: String = "shell"
    ): List<Int> {
        val syntax = CommentSyntax.of(language, emptyList())
        val file = SourceFile(path, checkNotNull(Languages.byId(language)), text)
        return Contracts(syntax).undocumented(file, CommentExtractor(syntax, exemptionComment).groups(file)).map {
            it.first
        }
    }

    private fun check(
        path: String,
        text: String,
        toml: String = "[comments]\nlanguages = [\"shell\"]\n"
    ): List<String> {
        val repository = GitRepository.init(dir.resolve("repo"))
        repository.write(path, text)
        val request = CheckRequest(repository.root, Config(Toml.parse(toml)), CheckTarget.Files(emptyList()))
        return CommentCheck().check(request).violations.map {
            "${it.path}:${it.line} ${it.message.substringAfterLast('(').removeSuffix(").")}"
        }
    }

    @Test
    fun `a function of a library outside a function body needs a doc comment right above it`() {
        val library =
            "# shellcheck shell=bash\n\n# Logs the message.\nlog() { :; }\n\nwarn() { log \"$*\"; }\n" +
                "# The roots.\n\nrequire_root() {\n    inner() { :; }\n}\n" +
                "# shellcheck disable=SC2034\nfunction die {\n    exit 1\n}\n"

        assertThat(undocumented("lib/common.sh", library)).containsExactly(6, 9, 13)
    }

    @Test
    fun `a function on the first or the last line of a body is in the body`() {
        val library = "# shellcheck shell=bash\n\n# Runs.\nrun() {\n    inner() { :; }; }\n"

        assertThat(undocumented("lib/run.sh", library)).isEmpty()
    }

    @ParameterizedTest
    @ValueSource(strings = ["bin/notify.sh", "tests/notify.bats", "tests/test_notify.sh", "lib/notify_test.sh"])
    fun `a script with a shebang and a test are no libraries`(path: String) {
        val shebang = if (path.startsWith("bin/")) "#!/usr/bin/env bash\n" else ""

        assertThat(undocumented(path, "${shebang}warn() { :; }\n")).isEmpty()
    }

    @Test
    fun `a language whose profile does not name a contract has none`() {
        assertThat(undocumented("lib/a.py", "def warn():\n    pass\n", "python")).isEmpty()
        assertThat(undocumented("lib/a.go", "package a\n\nfunc Warn() {}\n", "go")).isEmpty()
    }

    @Test
    fun `check-comments reports the contract by default and leaves it to an exemption comment or to the rules`() {
        val library =
            "# shellcheck shell=bash\n\nwarn() { :; }\n" +
                "# code-slop: allow contract-has-doc-comment the tests replace it\nfail() { :; }\n"

        val default = check("lib/common.sh", library)
        val others =
            check("lib/common.sh", library, "[comments]\nlanguages = [\"shell\"]\nrules = [\"short-pointer\"]\n")

        assertThat(default).containsExactly("lib/common.sh:3 contract-has-doc-comment")
        assertThat(others).isEmpty()
    }

    @Test
    fun `the bad example of contract-has-doc-comment of the shell profile is a library without its contract`() {
        val rule =
            Profile.bundled.single { it.id == "shell/comments" }.config.tables("rule").single {
                it.string("id") == "contract-has-doc-comment"
            }

        assertThat(undocumented("lib/common.sh", rule.string("bad")!!)).hasSize(1)
        assertThat(undocumented("lib/common.sh", rule.string("good")!!)).isEmpty()
    }
}

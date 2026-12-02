package de.seuhd.codeslop.cli.writing

import de.seuhd.codeslop.cli.check.CheckRequest
import de.seuhd.codeslop.cli.check.CheckTarget
import de.seuhd.codeslop.cli.checks.MessageCheck
import de.seuhd.codeslop.cli.checks.testing.GitRepository
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/**
 * `[messages]` of `code-slop.toml` names the languages and adds calls and commands to those of the comment profiles,
 * such as the shell functions `log` and `die` of seuhd-infra. Another key, a value of the wrong type, and a pattern
 * that is no regular expression fail `check-messages`.
 */
class MessageSettingsTest {
    @TempDir
    lateinit var dir: Path

    private fun config(toml: String) = Config(Toml.parse(toml))

    private fun file(
        path: String,
        language: String,
        text: String
    ) = SourceFile(path, Languages.byId(language)!!, text)

    @Test
    fun `reads the languages, the calls, and the commands of the table`() {
        val settings =
            MessageSettings.of(
                config(
                    "[messages]\nlanguages = ['shell']\ncalls = ['Violation', 'say\\w*']\ncommands = ['log', 'die']\n"
                )
            )

        assertThat(settings.languages).containsExactly("shell")
        assertThat(settings.calls.map { it.pattern }).containsExactly("Violation", "say\\w*")
        assertThat(settings.commands).containsExactlyInAnyOrder("log", "die")
        assertThat(settings.problems).isEmpty()
        assertThat(MessageSettings.of(Config.EMPTY)).isEqualTo(MessageSettings.NONE)
        assertThat(MessageSettings.of(config("[messages]\ncalls = []\n")).languages).isNull()
    }

    @Test
    fun `refuses an unknown key, a value of the wrong type, and a pattern that is no regular expression`() {
        val unknown = MessageSettings.of(config("[messages]\ncommand = ['log']\n"))
        val commands = MessageSettings.of(config("[messages]\ncommands = 'log'\n"))
        val calls = MessageSettings.of(config("[messages]\ncalls = [1]\n"))
        val languages = MessageSettings.of(config("[messages]\nlanguages = 'shell'\n"))
        val pattern = MessageSettings.of(config("[messages]\ncalls = ['say', 'log(']\n"))
        val table = MessageSettings.of(config("messages = ['log']\n"))

        assertThat(unknown.problems).singleElement().asString().contains("command")
        assertThat(commands.problems).singleElement().asString().contains("commands")
        assertThat(commands.commands).isEmpty()
        assertThat(calls.problems).singleElement().asString().contains("calls")
        assertThat(languages.problems).singleElement().asString().contains("languages")
        assertThat(pattern.problems).singleElement().asString().contains("log(")
        assertThat(pattern.calls.map { it.pattern }).containsExactly("say")
        assertThat(table.problems).singleElement().asString().contains("[messages]")
    }

    @Test
    fun `the commands of the repository join those of a profile with commands, and the calls those of every profile`() {
        val settings = MessageSettings.of(config("[messages]\ncalls = ['say']\ncommands = ['log', 'die']\n"))
        val shell =
            file(
                "bin/backup-gitlab.sh",
                "shell",
                "log \"Backing up the GitLab configuration\"\nx || die \"The backup failed\"\necho \"Done now\"\n"
            )
        val kotlin = file("Main.kt", "kotlin", "fun f() {\n    say(\"Read the file\")\n    log \"Not a command\"\n}\n")

        assertThat(Sources.messages(shell, settings).map { it.line to it.lines.single() })
            .containsExactly(1 to "Backing up the GitLab configuration", 2 to "The backup failed", 3 to "Done now")
        assertThat(Sources.messages(shell).map { it.lines.single() }).containsExactly("Done now")
        assertThat(Sources.messages(kotlin, settings).map { it.lines.single() }).containsExactly("Read the file")
    }

    @Test
    fun `check-messages reads the messages of the commands of the repository and fails on a problem of the table`() {
        val repository = GitRepository.init(dir.resolve("repo"))
        repository.write(
            "bin/gitlab-update-check.sh",
            "#!/usr/bin/env bash\nlog \"Heads-up: GitLab will be updated now\"\n" +
                "notify \"Heads-up: GitLab is down\"\n"
        )
        val toml =
            "[comments]\nlanguages = ['shell']\n[writing]\nkinds = ['message']\n" +
                "[vocabulary.avoid]\nheads-up = 'the fact, or nothing'\n"

        fun check(table: String) =
            MessageCheck().check(CheckRequest(repository.root, config(toml + table), CheckTarget.Files(emptyList())))

        val commands = check("[messages]\ncommands = ['log', 'notify']\n")
        val broken = check("[messages]\ncommands = ['log']\ncall = ['notify']\n")

        assertThat(commands.violations.map { it.path to it.line })
            .containsExactly("bin/gitlab-update-check.sh" to 2, "bin/gitlab-update-check.sh" to 3)
        assertThat(commands.violations).allMatch { "(no-avoided-words-in-messages" in it.message }
        assertThat(check("").violations).isEmpty()
        assertThat(broken.failures).singleElement().asString().contains("call")
        assertThat(broken.violations).isEmpty()
    }
}

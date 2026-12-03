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
    fun `a call through this has its simple and its qualified name, and super of a constructor is no call`() {
        val script =
            file(
                "src/extension/runtime.ts",
                "typescript",
                "export class Runtime extends Base {\n  constructor() {\n    super(\"Not a message\");\n  }\n" +
                    "  connect(): void {\n    this.host.notify(\"Mattermost: connected.\", \"info\");\n" +
                    "    this.deps.log(\"Ended the session.\");\n" +
                    "    host.notify(\"A plain call.\", \"info\");\n  }\n}\n"
            )

        fun messages(calls: String) =
            Sources
                .messages(script, MessageSettings.of(config("[messages]\ncalls = [$calls]\n")))
                .map { it.line to it.lines.single() }

        assertThat(messages("'notify', 'log', 'super', 'this'"))
            .containsExactly(
                6 to "Mattermost: connected.",
                6 to "info",
                7 to "Ended the session.",
                8 to "A plain call.",
                8 to "info"
            )
        assertThat(messages("'this\\.host\\.notify'")).containsExactly(6 to "Mattermost: connected.", 6 to "info")
        assertThat(messages("'host\\.notify'")).containsExactly(8 to "A plain call.", 8 to "info")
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

    @Test
    fun `reads the variables and the files, and refuses a variable that is no regular expression`() {
        val settings =
            MessageSettings.of(
                config("[messages]\nvariables = ['MESSAGES', '[A-Z_]+']\nfiles = ['src/*/texts.ts']\n")
            )
        val broken = MessageSettings.of(config("[messages]\nvariables = ['MESSAGES[']\nfiles = 'texts.ts'\n"))

        assertThat(settings.variables.map { it.pattern }).containsExactly("MESSAGES", "[A-Z_]+")
        assertThat(settings.files.map { it.matches("src/extension/texts.ts") }).containsExactly(true)
        assertThat(settings.problems).isEmpty()
        assertThat(broken.problems).hasSize(2).anyMatch { "MESSAGES[" in it }.anyMatch { "files" in it }
        assertThat(broken.variables).isEmpty()
    }

    @Test
    fun `the values of the variables of the repository are messages, such as the table of messages of seuhd-infra`() {
        val settings = MessageSettings.of(config("[messages]\nvariables = ['MESSAGES']\n"))
        val script =
            file(
                "bin/backup-gitlab.sh",
                "shell",
                "MESSAGES+=(\n    [usage]='Usage: backup-gitlab'\n" +
                    "    [backing_up_config]='Backing up the GitLab configuration'\n)\n" +
                    "declare -gA MESSAGES+=(\n    [duplicate_name]='MAC_HOSTS lists %s twice'\n" +
                    "    [bad_repo_dir]=\"The path '%s' of the repository has characters\"\n)\n" +
                    "MESSAGES[later]='Added later on'; KEYS=('Not a message here')\n" +
                    $$"awk -v installed=\"${MESSAGES[change_installed]}\" 'Not a message either'\n" +
                    "declare -gA MESSAGES=()\nMESSAGES[open\n"
            )

        assertThat(Sources.messages(script, settings).map { it.line to it.lines.single() }).containsExactly(
            2 to "Usage: backup-gitlab",
            3 to "Backing up the GitLab configuration",
            6 to "MAC_HOSTS lists %s twice",
            7 to "The path '%s' of the repository has characters",
            9 to "Added later on"
        )
        assertThat(Sources.messages(script)).isEmpty()
        assertThat(Sources.messages(file("lib/common.sh", "shell", "MESSAGES+="), settings)).isEmpty()
    }

    @Test
    fun `every string literal of a file of files is a message, as in the texts of pi-mattermost`() {
        val text =
            "/** The notice after the plugin replaced the connection of the session (ADR-005). */\n" +
                "export const REPLACED = \"Mattermost: another pi process connected this session.\";\n" +
                "export function noData(stallMs: number): string {\n" +
                $$"  return `could not be downloaded: no data for ${Math.round(stallMs / 1000)} s`;\n}\n"
        val settings = MessageSettings.of(config("[messages]\nfiles = ['src/*/texts.ts']\n"))
        val constants = MessageSettings.of(config("[messages]\nvariables = ['[A-Z][A-Z_]+']\n"))
        val launcher =
            "export const BYE_SENT =\n  \"Sent bye with the reason quit.\";\nconst label = \"Not a message\";\n"

        assertThat(Sources.messages(file("src/extension/texts.ts", "typescript", text), settings).map { it.line })
            .containsExactly(2, 4)
        assertThat(Sources.messages(file("src/extension/runtime.ts", "typescript", text), settings)).isEmpty()
        assertThat(
            Sources.messages(file("src/launcher/texts.ts", "typescript", launcher), constants).map { it.lines.single() }
        ).containsExactly("Sent bye with the reason quit.")
    }

    @Test
    fun `check-messages reads the variables and the files of the repository`() {
        val repository = GitRepository.init(dir.resolve("repo"))
        repository.write(
            "bin/gitlab-update-check.sh",
            "#!/usr/bin/env bash\nMESSAGES+=(\n    [announce]='Heads-up: GitLab will be updated to version %s'\n)\n"
        )
        repository.write("src/extension/texts.ts", "export const NOTICE = \"Heads-up: pi connected the session.\";\n")
        val toml =
            "[writing]\nkinds = ['message']\n[vocabulary.avoid]\nheads-up = 'the fact, or nothing'\n" +
                "[messages]\nlanguages = ['shell', 'typescript']\n"

        fun check(table: String) =
            MessageCheck().check(CheckRequest(repository.root, config(toml + table), CheckTarget.Files(emptyList())))

        val both = check("variables = ['MESSAGES']\nfiles = ['src/*/texts.ts']\n")

        assertThat(both.violations.map { it.path to it.line })
            .containsExactly("bin/gitlab-update-check.sh" to 3, "src/extension/texts.ts" to 1)
        assertThat(check("").violations).isEmpty()
    }
}

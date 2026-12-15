package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.lang.ShellWrappers
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Path

/** The simple commands of a shell line without reserved words and wrappers, as `Posts` and the guard read them. */
class ShellCommandsTest {
    private val files = mapOf("items.txt" to "1\n2\n", "notes.md" to "Notes.\n")

    private fun resolve(line: String): ShellCommands.Result = ShellCommands.of(line, ShellFiles({ files[it] }))

    private fun words(line: String): List<List<String>> = resolve(line).commands.map { it.words }

    private fun subcommands(result: ShellCommands.Result): List<String?> =
        result.commands.map { GitCommand.of(it.words)?.subcommand }

    @Test
    fun `reads a command that two wrappers reach once, and a line of many entry words up to a bound`() {
        val push = listOf("git", "push", "origin", "main")
        val twice = words("foo nohup env nice git push origin main").count { it == push }
        val many = resolve("foo" + " xargs bar".repeat(30) + "; git push origin main")

        assertThat(twice).isEqualTo(1)
        assertThat(many.skipped).anyMatch { "more than" in it }
    }

    @ParameterizedTest
    @ValueSource(strings = ["trap 'rm -rf build' EXIT", "trap -- 'rm -rf build' EXIT INT"])
    fun `reads the action of trap as a line that the shell runs`(line: String) {
        assertThat(words(line)).contains(listOf("rm", "-rf", "build"))
    }

    @ParameterizedTest
    @ValueSource(strings = ["trap - EXIT", "trap EXIT", "trap -l", "trap -p"])
    fun `does not read a command from trap when it resets or lists the traps`(line: String) {
        assertThat(words(line)).isEmpty()
    }

    @Test
    fun `reads a command behind 199 wrappers and skips one behind 200`() {
        val within = resolve("nohup ".repeat(MAX_NESTING - 1) + "git push --no-verify origin main")
        val past = resolve("nohup ".repeat(MAX_NESTING) + "git push --no-verify origin main")

        assertThat(within.skipped).isEmpty()
        assertThat(within.commands.map { it.words }).contains(listOf("git", "push", "--no-verify", "origin", "main"))
        assertThat(past.skipped).isNotEmpty()
        assertThat(past.commands).isEmpty()
    }

    @Test
    fun `lists a part that it skipped among the skipped parts, and not a part that it cannot read`() {
        val unread = listOf("nohup ".repeat(5000) + "true", "env -S 'gh pr view'").map { resolve(it).skipped }
        val read =
            listOf("nohup true", "f() { :; }", "sh -c 'echo x'", "sh missing.sh", "printf x | sh")
                .map { resolve(it).skipped }

        assertThat(unread).allSatisfy { assertThat(it).isNotEmpty() }
        assertThat(read).allSatisfy { assertThat(it).isEmpty() }
    }

    @Test
    fun `skips a nested text after the deadline or over the budget of nested text`() {
        val late = ShellCommands.of("sh -c 'ls'", ShellFiles({ null }), deadline = ShellCommands.Deadline(seconds = -1))
        val long = ShellCommands.of("sh -c 'ls -la'", ShellFiles({ null }), ShellCommands.Limits(text = 5))
        val within = ShellCommands.of("sh -c 'ls'", ShellFiles({ null }), ShellCommands.Limits(text = 5))

        assertThat(late.skipped).singleElement().asString().contains("-1 seconds")
        assertThat(long.skipped).singleElement().asString().contains("5 characters")
        assertThat(within.skipped).isEmpty()
        assertThat(within.commands.map { it.words }).contains(listOf("ls"))
    }

    @Test
    fun `reads each file once and parses a sourced file once, not a second time as an operand`() {
        var reads = 0
        val files = ShellFiles({ name -> "gh pr view\n".takeIf { name == "./lib.sh" }.also { reads++ } })

        val commands = ShellCommands.of(". ./lib.sh; . ./lib.sh; source ./lib.sh", files).commands.map { it.words }

        assertThat(reads).isEqualTo(1)
        assertThat(commands.count { it == listOf("gh", "pr", "view") }).isEqualTo(3)
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            $$"cat <<EOF\n${X:-$(gh pr view)}\nEOF",
            $$"echo \"${X:-$(gh pr view)}\"",
            $$"echo ${X:-`gh pr view`}",
            "echo $(( $(gh pr view) + 1 ))"
        ]
    )
    fun `reads the command substitutions in a parameter expansion and in an arithmetic expansion`(line: String) {
        assertThat(words(line)).contains(listOf("gh", "pr", "view"))
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "make push",
            "npm run push",
            $$"docker push \"$IMAGE\"",
            "sed -n '/git push/p' README.md",
            "sed -i.bak 's/git push --no-verify/git push/' docs/a.md",
            "awk '/git push/' f",
            "python3 -c \"print('push')\"",
            "jq -n '{\"a\": \"git push --no-verify\"}'",
            "ssh host 'git push --no-verify origin main'",
            "npm test -- --grep 'git push --no-verify'",
            "watch 'git status'",
            "man git-push",
            "rg -n git push docs"
        ]
    )
    fun `reads the word push as a push only as the subcommand of git`(line: String) {
        val result = resolve(line)

        assertThat(result.unchecked).isEmpty()
        assertThat(subcommands(result)).doesNotContain("push")
    }

    @ParameterizedTest
    @ValueSource(strings = ["watch git-push origin main", "watch /usr/lib/git-core/git-send-pack origin"])
    fun `reads a push program among the words of a command outside the table`(line: String) {
        assertThat(subcommands(resolve(line))).containsAnyOf("push", "send-pack")
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "sh code-slop.sh mutation --tool shell-sampler --run --tests ./t.sh --files ./a.sh out.tsv",
            "./code-slop.sh mutation --run --tests=./t.sh --files ./a.sh out.tsv",
            "bash mutation-run.sh . out 1 ./t.sh ./a.sh",
            "./mutation-run.sh . out 1 ./t.sh ./a.sh"
        ]
    )
    fun `reads the test command of a call of the CLI as a line that it runs, and its other operands as data`(
        line: String
    ) {
        val cli = "#!/bin/sh\nexec java -jar x.jar \"$@\"\n"
        val scripts =
            listOf("code-slop.sh", "./code-slop.sh", "mutation-run.sh", "./mutation-run.sh").associateWith { cli } +
                mapOf("./t.sh" to "#!/bin/sh\ngh pr view\n", "./a.sh" to "#!/bin/sh\ngh pr list\n")

        val found = ShellCommands.of(line, ShellFiles({ scripts[it] }), startsOnlyCli = { it == cli }).commands

        assertThat(found.map { it.words }).contains(listOf("gh", "pr", "view"))
        assertThat(found.map { it.words }).doesNotContain(listOf("gh", "pr", "list"))
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "code-slop mutation --tests 'gh pr view'",
            "code-slop.sh mutation --tests='gh pr view'",
            "java -jar code-slop-cli.jar mutation --tests 'gh pr view'",
            "mise x -- code-slop mutation --tests 'gh pr view'",
            "sh tools/cli.sh mutation --tests 'gh pr view'"
        ]
    )
    fun `reads the test command as a line in each form of a call of the CLI`(line: String) {
        val cli = "#!/bin/sh\nexec java -jar x.jar \"$@\"\n"
        val scripts = mapOf("tools/cli.sh" to cli)

        val found = ShellCommands.of(line, ShellFiles({ scripts[it] }), startsOnlyCli = { it == cli }).commands

        assertThat(found.map { it.words }).contains(listOf("gh", "pr", "view"))
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "time -o out.txt -p gh pr view",
            "nice -n 5 gh pr view",
            "nice --adjustment=5 gh pr view",
            "stdbuf -o L -e0 gh pr view",
            "exec -a name gh pr view",
            "timeout --signal=KILL -k 5 10 gh pr view",
            "env -i -u A -C dir B=1 gh pr view",
            "command -p gh pr view",
            "builtin gh pr view",
            "noglob gh pr view",
            "coproc gh pr view",
            "env -- gh pr view",
            "nice -10 gh pr view",
            "/usr/bin/env -u A gh pr view",
            "env -vu A gh pr view",
            "if ! { gh pr view; }; then :; fi",
            "until gh pr view; do :; done"
        ]
    )
    fun `removes the reserved words and the wrappers before the command`(line: String) {
        assertThat(words(line)).contains(listOf("gh", "pr", "view"))
    }

    @Test
    fun `removes each wrapper of the one table of the shell wrappers`() {
        val lines = ShellWrappers.ALL.values.map { "${it.name} ${"5 ".repeat(it.operands)}gh pr view" }

        assertThat(lines.map(::words)).allSatisfy { assertThat(it).contains(listOf("gh", "pr", "view")) }
    }

    @ParameterizedTest
    @ValueSource(strings = ["command -v gh", "command -V gh", "for f in a b; do :; done", "select x in a; do :; done"])
    fun `does not run a command for a query of command or the header of a loop`(line: String) {
        assertThat(words(line).flatten()).doesNotContain("gh", "f", "x")
    }

    @Test
    fun `gives the variable of for and select each word after in, or an expansion without in`() {
        val loops = listOf("for f in a 'b c'; do :; done", "select x in; do :; done", "for f; do :; done")

        val environments = loops.map { resolve(it).commands.first().environment }

        assertThat(environments).containsExactly(listOf("f=a", "f=b c"), listOf("x="), listOf("f=${ShellLine.MARK}"))
    }

    @Test
    fun `keeps the changes of the environment of each command, also of env and of a nested shell`() {
        val environments =
            listOf(
                "X=1 git push",
                "env -u A B=1 git push",
                "env -i git push",
                "X=1 bash -c \"git push\"",
                "X=1; git push"
            ).map { line -> resolve(line).commands.map { it.environment } }

        assertThat(environments).containsExactly(
            listOf(listOf("X=1")),
            listOf(listOf("-u A", "B=1")),
            listOf(listOf("-i")),
            listOf(listOf("X=1")),
            listOf(listOf("X=1"), emptyList())
        )
        assertThat(resolve("X=1; git push").commands.first().words).isEmpty()
    }

    @Test
    fun `names what it cannot follow`() {
        val unresolved =
            listOf(
                "f() { :; }",
                "function g { :; }",
                "case x in x) :;; esac",
                "alias g=gh",
                "env -S 'gh pr view'",
                "env --split-string='gh pr view'",
                $$"$GH pr view",
                $$"eval \"$CMD\"",
                $$"bash -c \"$SCRIPT\"",
                "make-script | sh"
            ).map { resolve(it).unchecked.single() }

        assertThat(unresolved).doesNotHaveDuplicates().hasSize(10)
        assertThat(unresolved).allMatch { it.startsWith("the ") }
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "env -vS 'gh pr view'",
            "env -S'gh pr view'",
            "env -iS 'gh pr view'",
            "/usr/bin/env -S 'gh pr view'",
            "env --split-string='gh pr view'",
            "env --split 'gh pr view'",
            "env --sp='gh pr view'"
        ]
    )
    fun `names the string of env -S in each spelling and does not run a command of it`(line: String) {
        val result = resolve(line)

        assertThat(result.skipped).isNotEmpty
        assertThat(result.commands.map { it.words }).doesNotContain(listOf("gh", "pr", "view"))
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "env -C dir gh pr view",
            "env --chdir=dir gh pr view",
            "env -vC dir gh pr view",
            "env --ch=dir gh pr view"
        ]
    )
    fun `names a command that env runs in another directory, and reads it as a command in an unknown directory`(
        line: String
    ) {
        val result = ShellCommands.of(line, ShellFiles({ null }, start = Path.of("/repo")))

        assertThat(result.unfollowed).isNotEmpty
        assertThat(result.commands.single { it.words == listOf("gh", "pr", "view") }.place()).isNull()
    }

    @Test
    fun `keeps the environment option of env in a group of short options`() {
        assertThat(resolve("env -vu A git push").commands.single().environment).containsExactly("-u A")
        assertThat(resolve("env -iv git push").commands.single().environment).containsExactly("-iv")
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            "env --ignore-environment git push | --ignore-environment",
            "env --ignore-env git push | --ignore-env",
            "env --un=GIT_DIR git push | --unset GIT_DIR",
            "env --unset GIT_DIR git push | --unset GIT_DIR"
        ]
    )
    fun `keeps a long environment option of env, also by a unique prefix of its name`(
        line: String,
        environment: String
    ) {
        assertThat(resolve(line).commands.single().environment).containsExactly(environment)
    }

    @ParameterizedTest
    @ValueSource(strings = ["env --frobnicate git push", "env --debug=x git push", "nohup --help git push"])
    fun `names a long option that the table lacks, and still reads the command after it`(line: String) {
        val result = resolve(line)

        assertThat(result.unfollowed).singleElement().asString().contains(line.split(' ')[1].substringBefore('='))
        assertThat(result.commands.map { it.words }).contains(listOf("git", "push"))
    }

    @Test
    fun `does not follow an alias without a definition, and names a script file that it cannot read`() {
        val unresolved = resolve("alias; bash scripts/x.sh; bash -c; sh -o errexit scripts/y.sh").unfollowed

        assertThat(unresolved).hasSize(2).allSatisfy { assertThat(it).contains("scripts/") }
    }

    @Test
    fun `names a script with a path from an expansion by the expansion, and not as a file named by the placeholder`() {
        val lines = listOf($$"R=\"$(pwd)/run.sh\"; sh \"$R\"", $$"R=.claude/hooks/; sh \"${R}code-slop.sh\"")

        val unresolved = lines.map { resolve(it).unfollowed.single() }

        assertThat(unresolved).allSatisfy {
            assertThat(it).doesNotContain(ShellLine.MARK, ShellLine.UNKNOWN, "run.sh", "code-slop.sh")
        }
        assertThat(unresolved.distinct()).hasSize(1)
    }

    @Test
    fun `follows a script file that sh, source, a dot, a redirection, or its path with a shebang runs`() {
        val scripts = mapOf("p.sh" to "#!/bin/sh\ngh pr view\n", "./p.sh" to "#!/bin/sh\ngh pr view\n")
        val lines =
            listOf(
                "sh p.sh",
                "source p.sh",
                ". p.sh",
                "sh -s < p.sh",
                "./p.sh",
                "bash -euo pipefail p.sh",
                "sh -oe pipefail p.sh",
                "sh - p.sh",
                "sh - < p.sh",
                "sh -s x < p.sh"
            )

        val found = lines.map { line -> ShellCommands.of(line, ShellFiles({ scripts[it] })).commands.map { it.words } }

        assertThat(found).allSatisfy { assertThat(it).contains(listOf("gh", "pr", "view")) }
    }

    @Test
    fun `takes a run of a script that only starts the CLI for a call with its arguments unless the line replaces it`() {
        val scripts = mapOf("cli.sh" to "#!/bin/sh\nexec java -jar x.jar \"$@\"\n", "p.sh" to "#!/bin/sh\ngh pr view\n")
        val cli = { text: String -> text == scripts["cli.sh"] }

        fun found(line: String) =
            ShellCommands.of(line, ShellFiles({ scripts[it] }), startsOnlyCli = cli).commands.map { it.words }

        assertThat(found("CODE_SLOP_ROOT=. sh cli.sh scan-tests --list a.sh")).containsExactly(
            listOf("cli.sh", "scan-tests", "--list", "a.sh")
        )
        assertThat(found("./cli.sh check-comments")).containsExactly(listOf("./cli.sh", "check-comments"))
        assertThat(found("cp p.sh cli.sh && sh cli.sh")).containsExactly(listOf("cp", "p.sh", "cli.sh"))
        assertThat(found("sh p.sh")).contains(listOf("gh", "pr", "view"))
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "dd of=run.sh < p.sh && sh run.sh",
            "cp /dev/stdin run.sh < p.sh && sh run.sh",
            "cat p.sh | tee run.sh && sh run.sh",
            "cat p.sh > run.sh && sh run.sh"
        ]
    )
    fun `reads a script that the line writes from the standard input or from the output of a command`(line: String) {
        val scripts = mapOf("p.sh" to "#!/bin/sh\ngh pr view\n", "run.sh" to "#!/bin/sh\nls\n")

        val found = ShellCommands.of(line, ShellFiles({ scripts[it] })).commands.map { it.words }

        assertThat(found).contains(listOf("gh", "pr", "view")).doesNotContain(listOf("ls"))
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "cp p.sh run.sh && sh run.sh",
            "mv p.sh run.sh && sh run.sh",
            "install p.sh run.sh && sh run.sh",
            "rsync p.sh run.sh && sh run.sh",
            "ditto p.sh run.sh && sh run.sh",
            "dd if=p.sh of=run.sh && sh run.sh",
            "cp p.sh q.sh run.sh && sh run.sh",
            "ln -sf p.sh run.sh && sh run.sh",
            "sed -i s/ls/pwd/ run.sh && sh run.sh",
            "gsed -i -f edit.sed run.sh && sh run.sh",
            "perl -pi -e s/ls/pwd/ run.sh && sh run.sh",
            "dd if=p.sh of=run.sh conv=notrunc && sh run.sh"
        ]
    )
    fun `names a script that a copy, a link, or an in-place edit replaced, as one it cannot read`(line: String) {
        val scripts = mapOf("p.sh" to "#!/bin/sh\ngh pr view\n", "run.sh" to "#!/bin/sh\nls\n")

        val result = ShellCommands.of(line, ShellFiles({ scripts[it] }))

        assertThat(result.unfollowed).singleElement().asString().contains("run.sh")
        assertThat(result.commands.map { it.words }).doesNotContain(listOf("ls"))
    }

    @Test
    fun `counts the commands of a sourced file toward the bound each time the line sources the file`() {
        val files = ShellFiles({ name -> "echo x\n".repeat(LIBRARY_COMMANDS).takeIf { name == "./lib.sh" } })
        val within = ShellCommands.of(List(MAX_RUNS / LIBRARY_COMMANDS) { ". ./lib.sh" }.joinToString("; "), files)
        val past = ShellCommands.of(List(MAX_RUNS / LIBRARY_COMMANDS + 1) { ". ./lib.sh" }.joinToString("; "), files)

        assertThat(within.skipped).isEmpty()
        assertThat(past.skipped).singleElement().asString().contains("$MAX_RUNS")
    }

    @ParameterizedTest
    @ValueSource(strings = ["bash -n p.sh", "sh -xn p.sh", "zsh -o noexec p.sh", "bash -nc 'gh pr view'"])
    fun `reads no command of a shell that runs none, as with -n`(line: String) {
        val scripts = mapOf("p.sh" to "#!/bin/sh\ngh pr view\n")

        val result = ShellCommands.of(line, ShellFiles({ scripts[it] }))

        assertThat(result.commands).isEmpty()
        assertThat(result.unchecked).isEmpty()
    }

    @Test
    fun `reads the standard input of a shell with -s, and not its arguments`() {
        val scripts = mapOf("p.sh" to "gh pr view\n", "input.sh" to "ls\n")

        val found = ShellCommands.of("sh -s p.sh < input.sh", ShellFiles({ scripts[it] })).commands.map { it.words }

        assertThat(found).contains(listOf("ls")).doesNotContain(listOf("gh", "pr", "view"))
    }

    @Test
    fun `counts the subshells around each command`() {
        val commands = resolve("(cd a; ls); git push > out.txt; bash -c \"cd b\"; echo x 2>&1").commands

        assertThat(commands.map { it.subshells }).containsExactly(1, 1, 0, 1, 0)
    }

    @Test
    fun `parses the string of nested shells up to a depth of eight`() {
        val nested = (1..8).fold("gh pr view") { line, _ -> "bash -c ${quote(line)}" }
        val deeper = "bash -c ${quote(nested)}"

        assertThat(words(nested)).contains(listOf("gh", "pr", "view"))
        assertThat(resolve(deeper).skipped).singleElement().asString().contains("8")
    }

    private fun quote(line: String): String = "'" + line.replace("'", "'\\''") + "'"

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            "bash -e -c 'gh pr view'|gh pr view",
            "sh -o errexit -c 'gh pr view'|gh pr view",
            "zsh +O x -c 'gh pr view'|gh pr view",
            "bash --norc -c -- 'gh pr view'|gh pr view",
            "dash -xc 'gh pr view' name|gh pr view",
            "ksh -c 'gh pr view'|gh pr view"
        ]
    )
    fun `parses the string of a shell after its options`(
        line: String,
        command: String
    ) {
        assertThat(words(line)).contains(command.split(' '))
    }

    @ParameterizedTest
    @ValueSource(strings = ["cat <<\"X", "cat <<'X", "cat <<\\", "echo \"open", "echo `open", "echo \\"])
    fun `reads a line that ends in an open quote or a backslash up to its end`(line: String) {
        assertThat(words("gh pr view\n$line").first()).containsExactly("gh", "pr", "view")
    }

    @Test
    fun `reads the standard input of a shell without a string as a line`() {
        assertThat(words("bash < notes.md; printf '%s' 'gh pr view' | sh -s")).contains(listOf("gh", "pr", "view"))
    }

    @Test
    fun `finds a posting tool, a shell, or a wrapper among the arguments of another command`() {
        val found = words("sudo -u bot gh pr view; doas timeout 5 glab mr view; ssh-agent bash -c 'git push'")

        assertThat(found).contains(listOf("gh", "pr", "view"), listOf("glab", "mr", "view"), listOf("git", "push"))
        assertThat(words("echo gh pr view; grep -r gh .")).doesNotContain(listOf("gh", "pr", "view"))
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '#',
        value = [
            "printf '%s' 'a b' | xargs gh x#gh x a b",
            "printf '%s' 'a b' | xargs -n 1 gh x#gh x a;gh x b",
            "printf '%s' 'a b' | xargs -n1 gh x#gh x a;gh x b",
            "printf '%s' 'a b' | xargs --max-args=1 gh x#gh x a;gh x b",
            "printf '%s' 'a,b' | xargs -d , gh x#gh x a b",
            "printf '%s' 'a,b' | xargs --delimiter=, -n 1 gh x#gh x a;gh x b",
            "printf '%s\\n' 'a b' 'c' | xargs -L 1 gh x#gh x a b;gh x c",
            "printf '%s\\n' 'a b' 'c' | xargs -l gh x#gh x a b;gh x c",
            "printf '%s\\n' 'a b' 'c' | xargs --max-lines=1 gh x#gh x a b;gh x c",
            "printf '%s\\n' a b | xargs -I {} gh x {} y#gh x a y;gh x b y",
            "printf '%s\\n' a b | xargs -i gh x {}#gh x a;gh x b",
            "printf '%s\\n' a b | xargs -iN gh x N#gh x a;gh x b",
            "printf '%s\\n' a b | xargs --replace=N gh x N#gh x a;gh x b",
            "xargs -a items.txt gh x#gh x 1 2",
            "xargs --arg-file=items.txt -n 1 gh x#gh x 1;gh x 2",
            "printf '%s' 'a' | xargs -0 -r -P 2 -s 99 -E END gh x#gh x a",
            "printf '%s' 'a' | xargs --null -- gh x#gh x a",
            "printf '%s' 'a' | xargs#echo a",
            "printf '%s' '' | xargs gh x#gh x"
        ]
    )
    fun `gives xargs the words of its standard input or of its file`(
        line: String,
        expected: String
    ) {
        val commands = expected.split(';').map { it.split(' ') }

        assertThat(words(line).filter { it.first() != "printf" }).isEqualTo(commands)
    }

    @Test
    fun `splits the input of xargs at blanks outside of quotes and keeps an escape`() {
        val line = "printf '%s' \"'a b' \\\"c d\\\" e\\\\ f\" | xargs gh x"

        assertThat(words(line).last()).containsExactly("gh", "x", "a b", "c d", "e f")
    }

    @Test
    fun `gives xargs a word that only the shell knows for an input that it cannot read`() {
        val missing = words("xargs -a missing.txt gh x").single()
        val unknown = words("make-items | xargs -I {} gh x {}").last()

        assertThat(missing).containsExactly("gh", "x", ShellLine.MARK)
        assertThat(unknown).containsExactly("gh", "x", ShellLine.MARK)
    }

    private companion object {
        const val MAX_NESTING = 200
        const val MAX_RUNS = 10_000
        const val LIBRARY_COMMANDS = 1_000
    }
}

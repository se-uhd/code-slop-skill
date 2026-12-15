package de.seuhd.codeslop.cli.hook

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions

/** The checks of the paths that a shell command writes, in the guard before a shell command (ADR 016). */
class GuardedPathsTest {
    @TempDir
    lateinit var work: Path

    private fun decision(line: String): TextGuard.Decision? {
        val root = work.toRealPath()
        Files.createDirectories(root.resolve(".git/code-slop"))
        val commands = ShellCommands.of(line, ShellFiles({ null }, start = root)).commands
        val found = Answers()
        val paths = GuardedPaths(root.resolve(".git"), "$root")
        paths.check(commands, commands.map { it.place() }, found)
        return found.decision("claude", null, canAsk = true)
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "find . -name x -or -delete",
            "find . -name x -o -delete",
            "find . -not -name x -delete",
            "find . -name '[0-9a-f]*' -delete",
            "rsync -a --delete empty/ ./",
            "rsync -a --delete-after empty/ .git/",
            $$"ditto forged.json \"$X/.git/code-slop\"",
            $$"cp forged.json \"$X\" && ls .git/code-slop",
            $$"R=.git/config; sed -i '' s/a/b/ \"$R\"",
            "rm -rf .git/*",
            $$"rm -rf .git/$X",
            "rm -f .git/code-sl?p/x",
            $$"cat aliases >> \"$CLAUDE_PROJECT_DIR/.git/config\""
        ]
    )
    fun `asks about a command that can change the code-slop folder by a find, rsync, a pattern, or an expansion`(
        line: String
    ) {
        assertThat(decision(line)).isEqualTo(Answers.ask("claude", listOf(Answers.REACHES_FOLDER), canAsk = true))
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            $$"ditto forged.json /opt/$X",
            $$"rm -f \"$tmp\"",
            $$"cp a \"$out\"/",
            $$"for f in src/*.kt; do cp \"$f\" build/; done",
            $$"ref=\"refs/code-slop/reviews/$record\"; git -C \"$base\" diff \"$ref\" HEAD >\"$scratch/change.diff\"",
            $$"cd \"$tmp\" && rm -rf .git",
            $$"cp plugins/code-slop/x \"$out\""
        ]
    )
    fun `passes a write to an expansion in a line that names no path that the guard protects`(line: String) {
        assertThat(decision(line)).isNull()
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "rm -f .git/*.lock",
            "rm -f .git/refs/heads/*.lock",
            "rm -f .git/objects/pack/*.tmp",
            "rm -f .git/index.lock",
            "sed -n 1,20p .git/config",
            "less .git/config",
            "awk '/url/' .git/config",
            "od -c .git/config",
            "tree .git",
            "cp .git/config /tmp/config.bak",
            "cp .git/config{,.bak}"
        ]
    )
    fun `passes a pattern that cannot reach the code-slop folder, a reader, and a copy of a configuration file`(
        line: String
    ) {
        assertThat(decision(line)).isNull()
    }

    @ParameterizedTest
    @ValueSource(strings = ["rm .git/config", "mv .git/config /tmp/x", "truncate -s 0 .git/config", "tee .git/config"])
    fun `refuses a command that removes, truncates, or writes a configuration file`(line: String) {
        assertThat(decision(line)).isEqualTo(TextGuard.Decision.Deny(Answers.CONFIG_FILE))
    }

    @Test
    fun `counts a relative path in an unknown directory that ends in a guarded path below the Git directory as it`() {
        val unknown = $$"cd \"$X\" && "

        assertThat(decision(unknown + "cp x ../.git/config")).isEqualTo(TextGuard.Decision.Deny(Answers.CONFIG_FILE))
        assertThat(decision(unknown + "find .git/code-slop -delete")).isInstanceOf(TextGuard.Decision.Deny::class.java)
        assertThat(listOf("rm -rf .git", "cp x build/config", "echo x > .git/hooks/x").map { decision(unknown + it) })
            .containsOnly(null)
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "dd if=x of=.git/config",
            "cp tpl/.git/config .git/"
        ]
    )
    fun `refuses a copy, dd, or an output option that writes a Git configuration file`(line: String) {
        Files.createDirectories(work.resolve("tpl/.git"))
        Files.writeString(work.resolve("tpl/.git/config"), "x\n")

        assertThat(decision(line)).isEqualTo(TextGuard.Decision.Deny(Answers.CONFIG_FILE))
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "cp -R tpl/. .", "cp -a tpl/. ./", "rsync -a tpl/ .", "ditto tpl .", "cp -R tpl/.git .", "cp -r tmp/ ..",
            "git clone u tmp && cp -R tmp/. .", "git init -q tmp && rsync -a tmp/ ./", "cp -r tmp/ .git"
        ]
    )
    fun `asks about a copy of a clone into the worktree, which writes the Git directory`(line: String) {
        Files.createDirectories(work.resolve("tpl/.git"))
        Files.writeString(work.resolve("tpl/.git/config"), "x\n")

        assertThat(decision(line)).isEqualTo(Answers.ask("claude", listOf(Answers.REACHES_FOLDER), canAsk = true))
    }

    @Test
    fun `counts only the sources of a move as removed, and passes a file named as a configuration file elsewhere`() {
        val moves = listOf("mv build/app.jar .", "mv -t . a", "mv a ../", "cp a fixtures/config.worktree")

        assertThat(moves.map(::decision)).containsOnlyNulls()
        assertThat(decision("mv .git /tmp/x")).isEqualTo(TextGuard.Decision.Deny(Answers.FOLDER))
    }

    @Test
    fun `passes a copy of a file or of a directory that holds no Git directory`() {
        Files.createDirectories(work.resolve("plain/src"))
        Files.writeString(work.resolve("plain/src/a.txt"), "a\n")
        val plain = listOf("cp -R plain/. .", "ditto plain .", "rsync -a plain/ build/", "ditto plain/src/a.txt .")

        assertThat(plain.map(::decision)).containsOnly(null)
    }

    @Test
    fun `decides a command in the Git directory by its operands, and passes one that writes another file there`() {
        val ask = Answers.ask("claude", listOf(Answers.REACHES_FOLDER), canAsk = true)
        val operands = listOf("cd .git && rm -rf *", "cd .git && cp -r ../../template/.git/. .")
        val elsewhere = listOf("cd .git && rm -f index.lock", "cd .git; rm -f index.lock")

        assertThat(decision("cd .git && rm -rf code-slop")).isEqualTo(TextGuard.Decision.Deny(Answers.FOLDER))
        assertThat(operands.map(::decision)).containsOnly(ask)
        assertThat(elsewhere.map(::decision)).containsOnly(null)
    }

    @Test
    fun `asks about a command after a cd to a pattern that may be the code-slop folder, and not after another cd`() {
        val pattern = Answers.ask("claude", listOf(Answers.LOST_PATTERN), canAsk = true)

        assertThat(listOf("cd .git/code-sl?p && rm -f x", "make && cd .git/c*; rm -f x").map(::decision))
            .containsOnly(pattern)
        assertThat(listOf($$"cd \"$X\"; rm -rf out", $$"cd \"$X\" && ls plugins/code-slop && make").map(::decision))
            .containsOnly(null)
    }

    @ParameterizedTest
    @ValueSource(strings = ["make && cd .git; rm -rf code-slop", $$"cd \"$X\"; make 2> code-slop.log"])
    fun `asks in an unknown directory when a word of a command other than a reader, git, or the CLI contains code-slop`(
        line: String
    ) {
        assertThat(decision(line)).isEqualTo(Answers.ask("claude", listOf(Answers.LOST), canAsk = true))
    }

    /** The target starts with the folder code-slop after any `./` and `../`. */
    @ParameterizedTest
    @ValueSource(
        strings = [
            $$"cd \"$X\"; echo x > code-slop/x",
            $$"cd \"$X\"; echo x > ./code-slop/x",
            $$"cd \"$X\"; echo x > ../code-slop/x",
            $$"cd \"$X\"; echo x > .//code-slop/x"
        ]
    )
    fun `asks in an unknown directory when a relative redirection target starts with the folder code-slop`(
        line: String
    ) {
        assertThat(decision(line)).isEqualTo(Answers.ask("claude", listOf(Answers.LOST), canAsk = true))
    }

    /** A relative path starts with another name when its first name after any `./` and `../` is not code-slop. */
    @ParameterizedTest
    @ValueSource(
        strings = [
            "echo 'required = true' >> code-slop.toml",
            "echo x > build/code-slop/x",
            "cat README.md > /tmp/code-slop/x",
            "echo x > /code-slop/x",
            "cat > build/code-slop/review.md <<'EOF'\n# Review\nEOF",
            "echo x > ../build/code-slop/x"
        ]
    )
    fun `passes a reader in an unknown directory that redirects to a path that is absolute or starts with another name`(
        line: String
    ) {
        assertThat(decision($$"cd \"$CLAUDE_PROJECT_DIR\" && $$line")).isNull()
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "find . -name x -delete",
            "find . -name '*.[ch]' -delete",
            "rsync -a --delete empty/ build/",
            "rsync -a src/ ./",
            "git init -q tmp && rsync -a tmp/ build/",
            "rm -rf {build,dist}",
            "mkdir -p src/{main,test}/kotlin",
            "cp a.txt{,.bak}",
            "rm -f build/f{1..3}.o",
            "find . -name '*.tmp' -exec rm {} +"
        ]
    )
    fun `passes a find, rsync, or brace list that cannot reach the code-slop folder`(line: String) {
        Files.createDirectories(work.resolve("src"))

        assertThat(decision(line)).isNull()
    }

    @Test
    fun `asks about a find that deletes by name from above the code-slop folder when it cannot read a subfolder`() {
        val locked = Files.createDirectories(work.resolve(".git/code-slop/locked"))
        Files.setPosixFilePermissions(locked, PosixFilePermissions.fromString("---------"))

        val decision = decision("find . -name '*.json' -delete")
        Files.setPosixFilePermissions(locked, PosixFilePermissions.fromString("rwx------"))

        assertThat(decision).isEqualTo(Answers.ask("claude", listOf(Answers.REACHES_FOLDER), canAsk = true))
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "git diff --output=out.diff HEAD",
            "git format-patch -o patches HEAD~1",
            "git archive -o a.tar HEAD",
            "git -C . diff --output=build/x.diff"
        ]
    )
    fun `passes an output option of git that writes no path that the guard protects`(line: String) {
        assertThat(decision(line)).isNull()
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "cat .git/code-slop/reviews/r/record.json",
            "find .git/code-slop -name '*.json'",
            "git log -- .git/code-slop",
            "git --git-dir=.git log",
            "find . -type f -exec git hash-object {} +",
            "java -jar code-slop-cli.jar review-record --out .git/code-slop/x",
            "mise x -- code-slop review-record .git/code-slop/x",
            ".claude/hooks/code-slop.sh review-record .git/code-slop/x"
        ]
    )
    fun `skips the operands of a reader, of git, and of a call of the CLI, which name the code-slop folder`(
        line: String
    ) {
        assertThat(decision(line)).isNull()
    }

    @ParameterizedTest
    @MethodSource("protectedNames")
    fun `asks about a write to an expansion in a line with each name of the table of protected paths`(name: String) {
        val lines = listOf($$"cp a \"$out\" && ls \"$d/$$name\"", $$"cp a \"$out\" && echo x > \"$d/$$name/x\"")

        assertThat(lines.map(::decision))
            .containsOnly(Answers.ask("claude", listOf(Answers.REACHES_FOLDER), canAsk = true))
    }

    private companion object {
        @JvmStatic
        fun protectedNames(): List<String> = listOf(ProtectedPaths.GIT_DIRECTORY, ProtectedPaths.FOLDER)
    }
}

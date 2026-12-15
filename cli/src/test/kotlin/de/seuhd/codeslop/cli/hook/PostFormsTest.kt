package de.seuhd.codeslop.cli.hook

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Files
import java.nio.file.Path

/**
 * The forms of a post that an agent writes, collected in the adversarial review of the text hooks. The hook reads the
 * text of each form that the parser follows. For any other form, it names what it cannot read and refuses the post.
 */
class PostFormsTest {
    @TempDir
    lateinit var work: Path

    @BeforeEach
    fun writeFiles() {
        Files.writeString(work.resolve("body.md"), "$BODY\n")
        Files.writeString(work.resolve("body.json"), "{\"body\": \"$BODY\"}")
        Files.writeString(
            work.resolve("query.json"),
            "{\"query\": \"mutation { addComment(input: {body: \\\"$BODY\\\"}) { x } }\"}"
        )
        Files.createDirectories(work.resolve("sub"))
    }

    private fun found(command: String): Found = Posts.ofCommand(command, work)

    @ParameterizedTest(name = "{0}")
    @MethodSource("compound", "wrappers", "files", "options", "api")
    fun `reads the text of a post in each form that the shell runs`(
        form: String,
        command: String
    ) {
        val found = found(command)

        assertThat(found.texts.map { it.body.trim() }).describedAs(form).contains(BODY)
        assertThat(found.unreadable).describedAs(form).isEmpty()
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("unreadable", "unreadableApi")
    fun `names the part that it cannot read in a post whose text only the shell knows`(
        form: String,
        command: String,
        part: String
    ) {
        assertThat(found(command).unreadable).describedAs(form).anyMatch { part in it }
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "echo gh pr create --body x",
            "eval \"$(ssh-agent -s)\" && git push origin main",
            $$"$EDITOR notes.md",
            "command -v gh",
            $$"for f in *.md; do wc -l \"$f\"; done",
            "bash scripts/release.sh",
            "gh pr view 12 --json body",
            "sudo apt-get install gh",
            "git push -o ci.skip origin main",
            "alias ll='ls -la'",
            "if gh pr view 12 >/dev/null; then echo open; fi",
            "printf '%s' 12 | xargs gh pr view",
            "gh api repos/o/r/pulls/1",
            "gh api -X DELETE repos/o/r/issues/comments/1",
            "gh api repos/o/r/issues/1/labels -f 'labels[]=bug'",
            "gh api graphql -f query='query { viewer { login } }'",
            "curl -s https://api.github.com/repos/o/r/issues",
            "curl -X POST https://example.com/hook -d '{\"body\": \"x\"}'",
            "curl -G https://gitlab.com/api/v4/projects/1/issues -d state=opened",
            $$"curl -X POST \"$HOOK\" -d @body.json"
        ]
    )
    fun `finds nothing in a line that posts nothing, also where the parser cannot follow the line`(command: String) {
        assertThat(found(command)).isEqualTo(Found())
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "gh pr merge 1 --squash --body x",
            "gh release create v1 --notes x",
            "ssh host 'gh pr comment 1 --body x'",
            "bash scripts/post.sh"
        ]
    )
    fun `leaves out the texts that the design names as out of scope`(command: String) {
        assertThat(found(command)).isEqualTo(Found())
    }

    private companion object {
        const val BODY = "Adds the parser and its tests."
        const val ENCODED = "Adds%20the%20parser%20and%20its%20tests."
        const val CREATE = "gh pr create --title T --body \"$BODY\""
        const val COMMENT = "gh pr comment 1 --body '$BODY'"
        const val GITHUB = "https://api.github.com"
        const val GITLAB = "https://gitlab.example.com/api/v4"

        private fun read(
            form: String,
            command: String
        ): Arguments = Arguments.of(form, command)

        private fun cannotRead(
            form: String,
            command: String,
            part: String
        ): Arguments = Arguments.of(form, command, part)

        @JvmStatic
        fun compound(): List<Arguments> =
            listOf(
                read("a group", "{ $CREATE; }"),
                read("a subshell", "( $CREATE )"),
                read("if", "if true; then $CREATE; fi"),
                read("a condition with gh", "if gh pr view 12 >/dev/null; then $COMMENT; fi"),
                read("for", $$"for n in 1; do gh pr comment \"$n\" --body '$$BODY'; done"),
                read("while", "while true; do $COMMENT; break; done"),
                read("until", "until false; do $COMMENT; done"),
                read("!", "! $CREATE")
            )

        @JvmStatic
        fun wrappers(): List<Arguments> =
            listOf(
                read("env with an assignment", "env GH_REPO=o/r $CREATE"),
                read("env -u", "env -u GH_TOKEN $COMMENT"),
                read("command", "command $CREATE"),
                read("exec", "exec $CREATE"),
                read("time", "time $CREATE"),
                read("time -p", "time -p $CREATE"),
                read("nohup", "nohup $CREATE &"),
                read("timeout", "timeout 60 $COMMENT"),
                read("timeout with options", "timeout -s KILL --preserve-status 1m $COMMENT"),
                read("nice", "nice -n 10 $COMMENT"),
                read("stdbuf", "stdbuf -oL $COMMENT"),
                read("wrappers in a row", "time timeout 60 env X=1 nohup $COMMENT"),
                read("sudo", "sudo -u bot $COMMENT"),
                read("xargs -0", "printf '%s' '$BODY' | xargs -0 gh pr create --title T --body"),
                read("xargs -I", "echo 1 | xargs -I {} gh pr comment {} --body '$BODY'"),
                read("xargs -n", "printf '%s\\n' '\"$BODY\"' | xargs -n 1 gh pr comment 1 --body"),
                read("bash -c", "bash -c '$CREATE'"),
                read("bash -lc", "bash -lc \"$COMMENT\""),
                read("sh -c", "sh -c \"$COMMENT\""),
                read("zsh -c", "zsh -c '$CREATE'"),
                read("bash with a heredoc", "bash <<'EOF'\n$COMMENT\nEOF"),
                read("eval", "eval '$CREATE'"),
                read("a command substitution", "url=$($COMMENT)"),
                read("backticks", "echo `$COMMENT`")
            )

        @JvmStatic
        fun files(): List<Arguments> =
            listOf(
                read("a process substitution", "gh pr create --title T --body-file <(cat body.md)"),
                read("/dev/fd/0", "gh pr create --title T --body-file /dev/fd/0 <<'EOF'\n$BODY\nEOF"),
                read(
                    "a file that the line writes",
                    "cat > note.md <<'EOF'\n$BODY\nEOF\ngh pr comment 1 --body-file note.md"
                ),
                read("tee", "printf '%s' '$BODY' | tee note.md >/dev/null && gh pr comment 1 -F note.md")
            )

        @JvmStatic
        fun options(): List<Arguments> =
            listOf(
                read("a group of short options", "gh pr create -dt T -db \"$BODY\""),
                read("-c push.pushOption", "git -c push.pushOption=merge_request.description=\"$BODY\" push"),
                read("a quoted name", "\"gh\" pr create --title T --body \"$BODY\""),
                read("an escaped name", "g\\h pr create --title T --body \"$BODY\""),
                read("a tab", "gh\tpr create --title T --body \"$BODY\""),
                read("a continued line", "gh \\\n  pr create --title T --body \"$BODY\""),
                read("gh pr close --comment", "gh pr close 1 --comment \"$BODY\""),
                read("gh issue close -c", "gh issue close 3 -c \"$BODY\""),
                read("-R before the verb", "gh pr -R o/r comment 1 --body \"$BODY\""),
                read("--repo before the noun", "gh --repo o/r pr comment 1 --body \"$BODY\""),
                read("glab mr comment", "glab mr comment 1 -m \"$BODY\"")
            )

        @JvmStatic
        fun api(): List<Arguments> =
            listOf(
                read("gh api -f body", "gh api repos/o/r/issues -f title=T -f body=\"$BODY\""),
                read("gh api replies", "gh api repos/o/r/pulls/1/comments/2/replies -f body=\"$BODY\""),
                read("gh api --input", "gh api repos/o/r/issues/1/comments --input body.json"),
                read("gh api --input -", "gh api repos/o/r/issues/1/comments --input - < body.json"),
                read("gh api -F @file", "gh api -X PATCH repos/o/r/issues/1 -F body=@body.md"),
                read("gh api review comments", "gh api repos/o/r/pulls/1/reviews -f 'comments[][body]=$BODY'"),
                read(
                    "gh api graphql",
                    "gh api graphql -f query='mutation { addComment(input: {body: \"$BODY\"}) { x } }'"
                ),
                read(
                    "gh api graphql with a variable",
                    $$"gh api graphql -f query='mutation($b: String!) { addComment(input: {body: $b}) { x } }' " +
                        "-f b='$BODY'"
                ),
                read(
                    "gh api graphql with a block string",
                    "gh api graphql -f query='mutation { addComment(input: {body: \"\"\"$BODY\"\"\"}) { x } }'"
                ),
                read("glab api", "glab api projects/1/merge_requests/1/notes -f body=\"$BODY\""),
                read(
                    "curl to GitHub",
                    "curl -X POST -H 'Authorization: token X' $GITHUB/repos/o/r/issues -d " +
                        "'{\"title\":\"T\",\"body\":\"$BODY\"}'"
                ),
                read(
                    "curl with a form",
                    "curl --request POST --header 'PRIVATE-TOKEN: x' $GITLAB/projects/5/issues/1/notes " +
                        "--data-urlencode 'body=$BODY'"
                ),
                read("curl with a query string", "curl -X POST '$GITLAB/projects/5/issues/1/notes?body=$ENCODED'"),
                read("curl with a form file", "curl -F 'body=<body.md' $GITLAB/projects/1/issues/1/notes"),
                read("curl to GraphQL", "curl -s $GITHUB/graphql -d @query.json"),
                read("curl with --json", "curl --json @body.json $GITHUB/repos/o/r/issues/1/comments")
            )

        @JvmStatic
        fun unreadable(): List<Arguments> =
            listOf(
                cannotRead(
                    "a variable",
                    $$"BODY=\"$$BODY\"; gh pr create --title T --body \"$BODY\"",
                    "gh pr create --body"
                ),
                cannotRead("sed", "gh pr create --title T --body \"$(sed -n p body.md)\"", "gh pr create --body"),
                cannotRead("a missing file", "gh pr comment 1 --body-file missing.md", "gh pr comment --body-file"),
                cannotRead(
                    "an unknown input",
                    "make-notes | gh pr comment 1 --body-file -",
                    "gh pr comment --body-file"
                ),
                cannotRead(
                    "a file of sed",
                    "sed s/a/b/ body.md > note.md && gh pr comment 1 -F note.md",
                    "--body-file"
                ),
                cannotRead(
                    "xargs with an unknown input",
                    "make-notes | xargs -0 gh pr create --title T --body",
                    "--body"
                ),
                cannotRead("eval of a variable", $$"CMD=\"$$COMMENT\"; eval \"$CMD\"", "eval"),
                cannotRead("sh -c of printf", "sh -c \"$(printf 'gh pr create --body %s' '$BODY')\"", "sh -c"),
                cannotRead("a function", "f() { gh pr create --title T --body \"$1\"; }; f '$BODY'", "function f"),
                cannotRead(
                    "the keyword function",
                    "function post { gh pr comment 1 --body \"$1\"; }; post x",
                    "function"
                ),
                cannotRead("an alias", "alias g=gh\ng pr create --title T --body '$BODY'", "alias"),
                cannotRead("a name from a variable", $$"$GH pr comment 1 --body '$$BODY'", "name of the command"),
                cannotRead(
                    "a name from a substitution",
                    "$(which gh) pr comment 1 --body '$BODY'",
                    "name of the command"
                ),
                cannotRead("case", "case x in x) $COMMENT;; esac", "case"),
                cannotRead("env -S", "env -S '$COMMENT'", "env -S"),
                cannotRead(
                    "a push option from a variable",
                    $$"O=merge_request.description=x; git push -o \"$O\"",
                    "git push -o"
                )
            )

        @JvmStatic
        fun unreadableApi(): List<Arguments> =
            listOf(
                cannotRead(
                    "gh api of a variable",
                    $$"gh api repos/o/r/issues/1/comments -f body=\"$BODY\"",
                    "comments body"
                ),
                cannotRead(
                    "gh api of a missing file",
                    "gh api repos/o/r/issues/1/comments --input missing.json",
                    "--input"
                ),
                cannotRead("gh api of no JSON", "gh api repos/o/r/issues/1/comments --input body.md", "--input"),
                cannotRead("a GraphQL query of a variable", $$"gh api graphql -f query=\"$Q\"", "query"),
                cannotRead(
                    "a GraphQL string of a variable",
                    $$"gh api graphql -f query=\"mutation { a(body: \\\"$B\\\") }\"",
                    "body"
                ),
                cannotRead("an endpoint of a variable", $$"gh api \"$URL\" -f body=\"$BODY\"", "body"),
                cannotRead("curl of a variable", "curl -X POST $GITHUB/repos/o/r/issues -d \"$(jq -n x)\"", "-d"),
                cannotRead(
                    "a URL of a variable",
                    $$"API=$$GITHUB/repos/o/r/issues; curl -X POST \"$API\" -d @body.json",
                    "URL"
                )
            )
    }
}

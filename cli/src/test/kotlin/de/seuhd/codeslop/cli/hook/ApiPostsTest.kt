package de.seuhd.codeslop.cli.hook

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Files
import java.nio.file.Path

/** The texts that a call of the API of GitHub or GitLab writes, from `gh api`, `glab api`, and `curl`. */
class ApiPostsTest {
    @TempDir
    lateinit var work: Path

    @BeforeEach
    fun writeFiles() {
        Files.writeString(work.resolve("body.md"), "From the file.")
        Files.writeString(work.resolve("body.json"), """{"title": "T", "body": "From JSON.", "labels": ["x"]}""")
        Files.writeString(work.resolve("list.json"), "[1, 2]")
        Files.writeString(
            work.resolve("query.graphql"),
            "mutation { addComment(input: {body: \"From the query.\"}) { x } }"
        )
        Files.writeString(
            work.resolve("graphql.json"),
            """{"query": "mutation(${'$'}b: String!) { a(input: {body: ${'$'}b}) { x } }", "variables": {"b": "B1",""" +
                """ "input": {"title": "T1"}}}"""
        )
    }

    private fun found(command: String): Found = Posts.ofCommand(command, work)

    private fun bodies(command: String): List<String> = found(command).texts.map { it.body }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "gh api -X PATCH repos/o/r/issues/1 -f body=B",
            "gh api --method=put repos/o/r/pulls/1/reviews/2 -f body=B",
            "gh api -XPOST repos/o/r/issues/1/comments --raw-field body=B",
            "gh api repos/o/r/issues/1/comments -F body=B",
            "gh api repos/o/r/pulls/comments/2/replies --field=body=B",
            "gh api -H 'Accept: x' --hostname h -p p repos/o/r/issues/1/comments -f body=B",
            "glab api projects/1/merge_requests/2/notes -f body=B",
            "glab api projects/1/merge_requests/2/discussions -f body=B",
            "gh api /repos/o/r/commits/abc/comments -f body=B"
        ]
    )
    fun `reads the body of a REST call that writes a text`(command: String) {
        assertThat(bodies(command)).containsExactly("B")
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "gh api repos/o/r/issues/1/comments",
            "gh api -X GET repos/o/r/issues -f state=open",
            "gh api -X DELETE repos/o/r/issues/comments/1 -f body=B",
            "gh api repos/o/r/labels -f name=x -f description=y",
            "gh api user -f name=x",
            "gh api",
            "gh api repos/o/r/issues -f labels=bug"
        ]
    )
    fun `finds nothing in a call that reads, deletes, or writes no text`(command: String) {
        assertThat(found(command)).isEqualTo(Found())
    }

    @Test
    fun `reads the title as no Markdown, a nested field, and the body of a file or of the standard input`() {
        val title = found("gh api repos/o/r/issues -f title=T -f 'comments[][body]=C'").texts
        val file = bodies("gh api -X PATCH repos/o/r/issues/1 -F body=@body.md")
        val stdin = bodies("gh api repos/o/r/issues/1/comments -F body=@- <<< 'From stdin.'")
        val raw = bodies("gh api repos/o/r/issues/1/comments -f body=@body.md")

        assertThat(title.map { it.label to it.markdown }).containsExactly(
            "gh api repos/o/r/issues title" to false,
            "gh api repos/o/r/issues comments[][body]" to true
        )
        assertThat(file).containsExactly("From the file.")
        assertThat(stdin).containsExactly("From stdin.\n")
        assertThat(raw).containsExactly("@body.md")
    }

    @Test
    fun `reads the JSON of --input from a file or the standard input`() {
        assertThat(bodies("gh api repos/o/r/issues --input body.json")).containsExactly("T", "From JSON.")
        assertThat(bodies("gh api repos/o/r/issues --input - < body.json")).containsExactly("T", "From JSON.")
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "gh api repos/o/r/issues/1/comments -F body=@missing.md",
            "gh api repos/o/r/issues/1/comments --input missing.json",
            "gh api repos/o/r/issues/1/comments --input body.md",
            "gh api repos/o/r/issues/1/comments --input list.json",
            "gh api repos/o/r/issues/1/comments -f body=\"\$BODY\"",
            "gh api \"\$ENDPOINT\" -f body=\"\$BODY\""
        ]
    )
    fun `names a body of a REST call that it cannot read`(command: String) {
        val found = found(command)

        assertThat(found.texts).isEmpty()
        assertThat(found.unreadable).singleElement().asString().startsWith("gh api ")
    }

    @Test
    fun `reads the strings and the variables of the text arguments of a GraphQL mutation`() {
        val literal = bodies("gh api graphql -f query='mutation { a(body: \"Say \\\"hi\\\"\\nnow\", x: \"y\") }'")
        val block = bodies("gh api graphql -f query='mutation { a(title: \"\"\"\n  A block\n  \"\"\") }'")
        val variable = bodies("gh api graphql -f query='mutation(\$t: String!) { a(description: \$t) }' -f t=V -f n=N")
        val nested = bodies("gh api graphql -f query='mutation(\$i: I!) { a(input: \$i) }' -F 'i[body]=Nested'")
        val file = bodies("gh api graphql -F query=@query.graphql")
        val document = bodies("gh api graphql --input graphql.json")

        assertThat(literal).containsExactly("Say \"hi\"\nnow")
        assertThat(block).containsExactly("A block")
        assertThat(variable).containsExactly("V")
        assertThat(nested).containsExactly("Nested")
        assertThat(file).containsExactly("From the query.")
        assertThat(document).containsExactly("B1", "T1")
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "gh api graphql -f query='query { viewer { login } }'",
            "gh api graphql -f owner=o",
            "gh api graphql -f query='mutation(\$b: String!) { a(body: \$b) }'"
        ]
    )
    fun `finds nothing in a GraphQL call without a mutation or without its variable`(command: String) {
        assertThat(found(command)).isEqualTo(Found())
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "gh api graphql -f query=\"\$QUERY\"",
            "gh api graphql -F query=@missing.graphql",
            "gh api graphql -f query='mutation { a(body: \"'\"\$B\"'\") }'"
        ]
    )
    fun `names a GraphQL query or string that it cannot read`(command: String) {
        assertThat(found(command).unreadable).singleElement().asString().startsWith("gh api graphql")
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "curl -X POST https://api.github.com/repos/o/r/issues/1/comments -d '{\"body\": \"B\"}'",
            "curl https://api.github.com/repos/o/r/issues/1/comments --data-binary '{\"body\": \"B\"}'",
            "curl -s -H 'x: y' https://github.example.com/api/v3/repos/o/r/issues/1/comments -d body=B",
            "curl https://gitlab.example.com/api/v4/projects/1/issues/1/notes --data-raw 'body=B'",
            "curl https://gitlab.example.com/api/v4/projects/1/issues/1/notes --data-urlencode body=B",
            "curl https://gitlab.example.com/api/v4/projects/1/issues/1/notes --form body=B",
            "curl https://gitlab.example.com/api/v4/projects/1/issues/1/notes --form-string body=B",
            "curl --url https://api.github.com/repos/o/r/issues/1/comments --json '{\"body\": \"B\"}'",
            "curl -X PUT 'https://gitlab.example.com/api/v4/projects/1/merge_requests/2?body=B'",
            "curl -d '{\"body\": \"B\"}' \"\$GITLAB/api/v4/projects/1/issues/1/notes\"",
            "curl -T reply.json https://api.github.com/repos/o/r/issues/comments/3"
        ]
    )
    fun `reads the body of curl to the API of GitHub or GitLab`(command: String) {
        Files.writeString(work.resolve("reply.json"), """{"body": "B"}""")

        assertThat(bodies(command)).containsExactly("B")
    }

    @Test
    fun `reads the files and the forms of the body options of curl`() {
        val url = "https://gitlab.example.com/api/v4/projects/1/issues/1/notes"

        assertThat(bodies("curl $url -d @body.json")).containsExactly("T", "From JSON.")
        assertThat(bodies("curl $url -d @- < body.json")).containsExactly("T", "From JSON.")
        assertThat(bodies("curl $url --data-raw '@body.md'")).isEmpty()
        assertThat(bodies("curl $url --data-urlencode body@body.md")).containsExactly("From the file.")
        assertThat(bodies("curl $url --data-urlencode =B --data-urlencode body=x%20y")).containsExactly("x%20y")
        assertThat(
            bodies("curl $url -F 'body=<body.md' -F 'title=@body.md'")
        ).containsExactly("From the file.", "From the file.")
        assertThat(bodies("curl $url --form-string 'body=@body.md'")).containsExactly("@body.md")
        assertThat(bodies("curl $url --form-string 'body=Tom & Jerry+1'")).containsExactly("Tom & Jerry+1")
        assertThat(bodies("curl $url -d 'title=T&body=Two%20words+here'")).containsExactly("T", "Two words here")
    }

    @Test
    fun `reads an at sign in a text of curl as text, every text of a list in JSON, and names a missing file`() {
        val url = "https://gitlab.example.com/api/v4/projects/1/issues/1/notes"
        Files.writeString(
            work.resolve("review.json"),
            """{"comments": [{"body": "C1"}, {"path": "a", "body": "C2"}]}"""
        )

        val mail = bodies("curl $url --data-urlencode 'body=Ask a@b.example'")
        val list = bodies("gh api repos/o/r/pulls/1/reviews --input review.json")
        val missing = found("curl $url -d @missing.json").unreadable

        assertThat(mail).containsExactly("Ask a@b.example")
        assertThat(list).containsExactly("C1", "C2")
        assertThat(missing).singleElement().asString().contains("missing.json")
    }

    @Test
    fun `reads a GraphQL mutation of curl`() {
        assertThat(bodies("curl https://api.github.com/graphql -d @graphql.json")).containsExactly("B1", "T1")
        assertThat(
            bodies("curl https://gitlab.example.com/api/graphql --json @graphql.json")
        ).containsExactly("B1", "T1")
    }

    @Test
    fun `reads a GraphQL mutation behind a URL with a slash at its end and with variables in a list`() {
        Files.writeString(
            work.resolve("list.graphql.json"),
            """{"query": "mutation(${'$'}i: [I!]) { a(input: ${'$'}i) { x } }", "variables": {"i": [{"body": "L1"}]}}"""
        )

        assertThat(bodies("curl https://api.github.com/graphql/ -d @graphql.json")).containsExactly("B1", "T1")
        assertThat(bodies("gh api graphql --input list.graphql.json")).containsExactly("L1")
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "curl -s https://api.github.com/repos/o/r/issues",
            "curl -G https://gitlab.com/api/v4/projects/1/issues -d state=opened",
            "curl -G https://api.github.com/repos/o/r/issues/1/comments -d body=B",
            "curl --get https://api.github.com/repos/o/r/issues/1/comments -d body=B",
            "curl -X GET https://api.github.com/repos/o/r/issues -d x=y",
            "curl -X POST https://example.com/issues -d '{\"body\": \"B\"}'",
            "curl -X POST https://api.github.com/user -d '{\"body\": \"B\"}'",
            "curl -X POST \"\$HOOK\" -d @body.json",
            "curl -o out.json -X POST https://api.github.com/repos/o/r/issues/1/labels -d '{\"labels\": [\"x\"]}'"
        ]
    )
    fun `finds nothing in curl that reads or writes no text of GitHub or GitLab`(command: String) {
        assertThat(found(command)).isEqualTo(Found())
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "curl https://api.github.com/repos/o/r/issues/1/comments -d \"\$(jq -n x)\"",
            "curl https://api.github.com/repos/o/r/issues/1/comments -d @missing.json",
            "curl https://api.github.com/repos/o/r/issues/1/comments --json @body.md",
            "curl https://api.github.com/repos/o/r/issues/1/comments -d '{\"body\": '\"\$B\"'}'",
            "API=https://api.github.com/repos/o/r/issues; curl -X POST \"\$API\" -d @body.json"
        ]
    )
    fun `names a body or a URL of curl that it cannot read`(command: String) {
        assertThat(found(command).unreadable).singleElement().asString().startsWith("curl ")
    }
}

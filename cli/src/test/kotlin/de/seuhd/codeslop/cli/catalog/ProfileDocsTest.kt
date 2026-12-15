package de.seuhd.codeslop.cli.catalog

import de.seuhd.codeslop.cli.config.Config
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class ProfileDocsTest {
    @TempDir
    lateinit var plugin: Path

    private fun write(
        path: String,
        text: String
    ) {
        Files.createDirectories(plugin.resolve(path).parent)
        Files.writeString(plugin.resolve(path), text)
    }

    private fun render(): String = ProfileDocs(Profile.load(Resources(plugin))).render()

    private fun section(
        document: String,
        heading: String
    ): String = document.substringAfter(heading).substringBefore("\n## ")

    private fun applies(
        document: String,
        heading: String
    ): String =
        document
            .substringAfter(heading)
            .lines()
            .drop(1)
            .first { it.isNotBlank() }

    @Test
    fun `shows the examples of each entry in a code block of the language`() {
        write(
            "profiles/kotlin/junit5/profile.toml",
            "title = \"JUnit 5\"\n[[rule]]\nid = \"always-passing-test\"\nbad = \"\"\"\n  assertTrue(true)\n\"\"\"\n" +
                "good = \"check()\"\n[[rule]]\nid = \"runner-skips-test-form\"\ntool = \"lint-tool\"\n"
        )

        val document = render()

        assertThat(
            document
        ).contains("## kotlin/junit5: JUnit 5", "### always-passing-test", "```kotlin\nassertTrue(true)\n```")
        assertThat(document).contains("```kotlin\ncheck()\n```", "`lint-tool`")
        assertThat(section(document, "### runner-skips-test-form")).doesNotContain("```")
    }

    @Test
    fun `names the syntax that change-weakens-test counts, with the calls of the functions of the tests`() {
        write("profiles/kotlin/junit5/profile.toml", "[diff]\nassertions = ['assert']\nskips = ['skip']\n")
        write("profiles/go/testing/profile.toml", "[diff]\nassertions = ['t.Error']\n")
        write("profiles/kotlin/testcontainers/profile.toml", "[diff]\nskips = ['disabled']\n")

        val document = render()
        val line = { heading: String -> section(document, heading).replace("\n", " ") }

        assertThat(line("## kotlin/junit5")).contains(
            "counts the assertions that match `assert`, each call of a function of the tests as the assertions of " +
                "its body, and the skips that match `skip`."
        )
        assertThat(line("## go/testing")).contains(
            "counts the assertions that match `t.Error` and each call of a function of the tests as the assertions " +
                "of its body."
        )
        assertThat(line("## kotlin/testcontainers")).contains("counts the skips that match `disabled`.")
    }

    @Test
    fun `names the markers and build markers that a profile applies to`() {
        write(
            "profiles/kotlin/junit5/profile.toml",
            "markers = [\"marker-a\", \"marker-b\"]\n[[build]]\nfile = \"pom.xml\"\ncontains = \"junit\"\n"
        )
        write("profiles/go/testing/profile.toml", "title = \"testing\"\n")

        val document = render()

        assertThat(applies(document, "## kotlin/junit5")).contains("`marker-a`", "`marker-b`", "`pom.xml`")
        assertThat(applies(document, "## go/testing")).contains("go").doesNotContain("`")
    }

    @Test
    fun `names the language of a profile with only build markers`() {
        write("profiles/kotlin/junit5/profile.toml", "[[build]]\nfile = \"pom.xml\"\ncontains = \"junit\"\n")

        assertThat(applies(render(), "## kotlin/junit5")).contains("`pom.xml`")
    }

    @Test
    fun `lists the rules that a native tool covers`() {
        write(
            "profiles/kotlin/junit5/profile.toml",
            "[[native]]\ntool = \"lint-tool\"\ncovers = [\"always-passing-test\", \"runner-skips-test-form\"]\n" +
                "rules = [\"EmptyBlock\", \"Unused\"]\n"
        )

        val document = render()

        assertThat(
            document
        ).contains("`lint-tool`", "always-passing-test, runner-skips-test-form", "- EmptyBlock\n", "- Unused\n")
    }

    @Test
    fun `puts the profiles of the other catalogs one level deeper after the profiles of the tests`() {
        write(
            "profiles/kotlin/comments/profile.toml",
            "kind = \"comments\"\ntitle = \"KDoc\"\n[[rule]]\nid = \"comment-is-a-pointer\"\n"
        )
        write("profiles/kotlin/junit5/profile.toml", "title = \"JUnit 5\"\n[[rule]]\nid = \"always-passing-test\"\n")

        val document = render()
        val tests = document.indexOf("\n## kotlin/junit5: JUnit 5\n")
        val comments = document.indexOf("\n### kotlin/comments: KDoc\n")

        assertThat(tests).isNotNegative().isLessThan(comments)
        assertThat(
            document
        ).contains(
            "\n#### comment-is-a-pointer\n",
            "\n### always-passing-test\n"
        ).doesNotContain("\n## kotlin/comments")
        assertThat(applies(document, "### kotlin/comments")).contains("comments")
    }

    @Test
    fun `sorts the profiles of each kind by their ID`() {
        fun profile(
            id: String,
            kind: String
        ) = Profile(id, "kotlin", kind, emptyList(), emptyList(), emptyList(), emptyList(), Config.EMPTY)

        val profiles =
            listOf(
                profile("kotlin/b", "tests"),
                profile("kotlin/y", "comments"),
                profile("kotlin/a", "tests"),
                profile("kotlin/x", "comments")
            )

        val headings = ProfileDocs(profiles).render().lines().filter { Regex("^#+ kotlin/").containsMatchIn(it) }

        assertThat(headings.map { it.substringBefore(':') })
            .containsExactly("## kotlin/a", "## kotlin/b", "### kotlin/x", "### kotlin/y")
    }

    @Test
    fun `names the calls of the checks of doubles and the calls of their results`() {
        write(
            "profiles/go/testify/profile.toml",
            "[doubles]\nchecks = [\"On\", \"Assert\\\\w*\"]\nresults = [\"Return\"]\n"
        )
        write("profiles/go/gomock/profile.toml", "[doubles]\nchecks = [\"EXPECT\"]\n")
        write("profiles/go/testing/profile.toml", "title = \"testing\"\n")

        val document = render()

        assertThat(section(document, "## go/testify")).contains("`On`", "`Assert\\w*`", "`Return`")
        assertThat(section(document, "## go/gomock")).contains("`EXPECT`").doesNotContain("`Return`")
        assertThat(section(document, "## go/testing")).doesNotContain("`")
    }

    @Test
    fun `names the calls of the searches and their matchers, also without matchers`() {
        write("profiles/typescript/jest/profile.toml", "[searches]\ncalls = [\"queryByText\"]\npresent = [\"seen\"]\n")
        write("profiles/typescript/vitest/profile.toml", "[searches]\ncalls = [\"getByText\"]\n")

        val document = render()

        assertThat(section(document, "## typescript/jest")).contains("`queryByText`", "`seen`")
        assertThat(section(document, "## typescript/vitest")).contains("`getByText`")
    }

    @Test
    fun `does not render a section of other catalogs when every profile belongs to the tests`() {
        write("profiles/kotlin/junit5/profile.toml", "title = \"JUnit 5\"\n")

        assertThat(render().lines().filter { it.startsWith("## ") }).containsExactly("## kotlin/junit5: JUnit 5")
    }
}

package de.seuhd.codeslop.cli.catalog

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.entry
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.nio.file.Files
import java.nio.file.Path

class CatalogTest {
    @TempDir
    lateinit var plugin: Path

    private fun write(
        path: String,
        text: String
    ) {
        Files.createDirectories(plugin.resolve(path).parent)
        Files.writeString(plugin.resolve(path), text)
    }

    @ParameterizedTest
    @CsvSource("deterministic, DETERMINISTIC", "Heuristic, HEURISTIC", "JUDGMENT, JUDGMENT")
    fun `reads the detection of a rule in any case`(
        value: String,
        expected: Detection
    ) {
        assertThat(Detection.parse(value)).isEqualTo(expected)
    }

    @Test
    fun `has no detection for a rule without one or with an unknown one, which the check of the rule sets refuses`() {
        assertThat(Detection.parse(null)).isNull()
        assertThat(Detection.parse("manual")).isNull()
    }

    @Test
    fun `reads the rules of each rule set and finds a rule by its key`() {
        write(
            "rules/tests.toml",
            "[[rule]]\nid = \"asserts-only-own-setup\"\ntitle = \"One\"\nbaseline = true\n[[rule]]\ntitle = \"No ID\"\n"
        )
        write("rules/commits.toml", "[[rule]]\nid = \"C1\"\ndetection = \"deterministic\"\n")
        write("rules/README.md", "[[rule]]\nid = \"R1\"\n")

        val catalog = Catalog.load(Resources(plugin))
        val tests = catalog["asserts-only-own-setup"]
        val commits = catalog["C1"]

        assertThat(listOf(tests?.catalog, tests?.baseline, tests?.detection))
            .containsExactly("tests", true, null)
        assertThat(listOf(commits?.catalog, commits?.baseline, commits?.detection))
            .containsExactly("commits", false, Detection.DETERMINISTIC)
        assertThat(catalog[""]?.title).isEqualTo("No ID")
        assertThat(catalog["R1"]).isNull()
    }

    @Test
    fun `reads the rule sets and the profiles of the plugin from the build directory`() {
        assertThat(Catalog.bundled["neverfail-test"]?.catalog).isEqualTo("tests")
        assertThat(Profile.bundled.map { it.id }).contains("kotlin/junit5")
    }

    @Test
    fun `reads a profile with its markers, build markers, entries, and rules that do not apply`() {
        write(
            "profiles/kotlin/junit5/profile.toml",
            "markers = [\"org\\\\.junit\"]\n[[build]]\nfile = \"build.gradle.kts\"\ncontains = \"junit\"\n" +
                "[[rule]]\nid = \"neverfail-test\"\n[[not-applicable]]\nid = \"undiscovered-test\"\n" +
                "reason = \"r\"\n"
        )
        write("profiles/kotlin/comments/profile.toml", "kind = \"comments\"\n")
        write("profiles/kotlin/README.md", "kind = \"comments\"\n")

        val profiles = Profile.load(Resources(plugin)).associateBy { it.id }
        val junit = profiles.getValue("kotlin/junit5")

        assertThat(profiles.keys).containsExactly("kotlin/comments", "kotlin/junit5")
        assertThat(junit.language).isEqualTo("kotlin")
        assertThat(junit.kind).isEqualTo(Profile.TESTS)
        assertThat(junit.markers.single().containsMatchIn("import org.junit.Test")).isTrue()
        val build = junit.buildMarkers.single()

        assertThat(build.file).isEqualTo("build.gradle.kts")
        assertThat(build.contains.containsMatchIn("testImplementation(junit)")).isTrue()
        assertThat(build.contains.containsMatchIn("testImplementation(kotest)")).isFalse()
        assertThat(junit.entries).containsExactly(Profile.Ref("neverfail-test"))
        assertThat(junit.notApplicable).containsExactly(Profile.Ref("undiscovered-test"))
        assertThat(profiles.getValue("kotlin/comments").kind).isEqualTo("comments")
    }

    @Test
    fun `lists the files of a directory by their relative path and nothing for a missing directory`() {
        write("rules/tests.toml", "a")
        write("rules/sub/b.toml", "b")

        val resources = Resources(plugin)

        assertThat(resources.list("rules")).containsExactly(
            entry("sub/b.toml", "b"),
            entry("tests.toml", "a")
        )
        assertThat(resources.list("missing")).isEmpty()
        assertThat(resources.list("rules/tests.toml")).isEmpty()
    }

    @Test
    fun `skips a link to a missing file`() {
        write("rules/tests.toml", "a")
        Files.createSymbolicLink(plugin.resolve("rules/gone.toml"), plugin.resolve("missing.toml"))

        assertThat(Resources(plugin).list("rules").keys).containsExactly("tests.toml")
    }

    @Test
    fun `reads a file and an empty text for a missing file or a directory`() {
        write("hooks/a.sh", "#!/bin/sh\n")

        val resources = Resources(plugin)

        assertThat(resources.read("hooks/a.sh")).isEqualTo("#!/bin/sh\n")
        assertThat(resources.read("hooks/missing.sh")).isEmpty()
        assertThat(resources.read("hooks")).isEmpty()
    }

    @Test
    fun `reads the plugin of a checkout under its plugin directory`() {
        write("plugins/code-slop/rules/tests.toml", "x")

        assertThat(Resources.repository(plugin).list("rules").keys).containsExactly("tests.toml")
    }
}

package de.seuhd.codeslop.cli.catalog

import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.kotlin.KotlinLanguage
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.Hit
import de.seuhd.codeslop.cli.tests.ScanContext
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class CatalogCheckTest {
    @TempDir
    lateinit var plugin: Path

    private class Fake(
        override val rule: String,
        override val profile: String
    ) : Detector {
        override fun detect(
            file: SourceFile,
            context: ScanContext
        ): List<Hit> = emptyList()
    }

    private fun write(
        path: String,
        text: String
    ) {
        Files.createDirectories(plugin.resolve(path).parent)
        Files.writeString(plugin.resolve(path), text)
    }

    private fun violations(vararg detectors: Detector): List<String> {
        val resources = Resources(plugin)
        val check = CatalogCheck(resources, detectors.toList(), emptyList(), listOf(KotlinLanguage()))
        val documents =
            CatalogDocs(
                Catalog.load(resources),
                Profile.load(resources),
                detectors.toList(),
                resources
            ).render()
        return check.check(documents).violations.map { it.toString() }
    }

    private val rules =
        "[[rule]]\nid = \"N1\"\ntitle = \"Skipped\"\ndetection = \"deterministic\"\n" +
            "[[rule]]\nid = \"N2\"\ntitle = \"Not found\"\ndetection = \"deterministic\"\n"

    @Test
    fun `accepts layers that refer to each other`() {
        write("rules/tests.toml", rules)
        write(
            "profiles/kotlin/junit5/profile.toml",
            "[[rule]]\nid = \"N1\"\nbad = 'a'\ngood = 'b'\n[[not-applicable]]\nid = \"N2\"\nreason = \"r\"\n"
        )

        assertThat(violations(Fake("N1", "kotlin/junit5"))).isEmpty()
    }

    @Test
    fun `reports unknown rules and profiles, missing examples, and missing coverage`() {
        write("rules/tests.toml", rules)
        write("profiles/kotlin/junit5/profile.toml", "[[rule]]\nid = \"X9\"\n")

        val violations = violations(Fake("N1", "kotlin/junit5"), Fake("N7", "kotlin/other"))

        assertThat(violations).anyMatch { "unknown rule N7" in it }
        assertThat(violations).anyMatch { "unknown profile kotlin/other" in it }
        assertThat(violations).anyMatch { "unknown rule X9" in it }
        assertThat(violations).anyMatch { "no bad and good example of N1" in it }
        assertThat(violations).anyMatch { "no detector of N2" in it }
    }

    @Test
    fun `reports a general rule that names a language or a tool`() {
        write(
            "rules/tests.toml",
            "[[rule]]\nid = \"N1\"\ntitle = \"A test in Kotlin that ESLint flags\"\ndetection = \"judgment\"\n"
        )

        assertThat(violations()).anyMatch { "names kotlin" in it }.anyMatch { "names ESLint" in it }
    }
}

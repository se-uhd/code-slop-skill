package de.seuhd.codeslop.cli

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.yaml.snakeyaml.LoaderOptions
import org.yaml.snakeyaml.Yaml
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.name
import kotlin.io.path.readText

/**
 * The skill headers of the plugin against the limits of the Agent Skills format. The test reads a header as pi does, up
 * to the first line that starts with `---`. At startup, pi warns about a description of more than 1,024 characters.
 */
class SkillHeadersTest {
    private val skills: Path = Path.of(System.getProperty("user.dir")).parent.resolve("plugins/code-slop/skills")

    private fun headers(): Map<String, Map<*, *>> =
        Files.list(skills).use { dirs ->
            dirs.filter { Files.isRegularFile(it.resolve("SKILL.md")) }.toList().associate { dir ->
                dir.name to header(dir.resolve("SKILL.md").readText())
            }
        }

    private fun header(text: String): Map<*, *> {
        val yaml = HEADER.find(text)?.groupValues?.get(1) ?: return emptyMap<Any, Any>()
        val options = LoaderOptions().apply { isAllowDuplicateKeys = false }
        return (Yaml(options).load<Any?>(yaml) as? Map<*, *>).orEmpty()
    }

    @Test
    fun `each skill has a name of its directory with at most 64 lowercase letters, digits, and hyphens`() {
        val headers = headers()

        assertThat(headers).containsKey("review-comments")
        assertThat(headers).allSatisfy { dir, fields ->
            assertThat(fields["name"] as? String)
                .isEqualTo(dir)
                .hasSizeLessThanOrEqualTo(MAX_NAME)
                .matches(NAME.pattern)
        }
    }

    @Test
    fun `each skill has a description of at most 1024 characters that install copies without a change`() {
        assertThat(headers()).allSatisfy { _, fields ->
            val description = fields["description"] as? String
            assertThat(description).isNotBlank().hasSizeLessThanOrEqualTo(MAX_DESCRIPTION)
            assertThat(description).doesNotContain("<skill-dir>")
        }
    }

    @Test
    fun `reads a description over several lines whole and refuses a second key`() {
        val folded = header("---\nname: a\ndescription: >-\n  first line\n  second line\n---\n")

        assertThat(folded["description"]).isEqualTo("first line second line")
        assertThatThrownBy { header("---\nname: a\ndescription: long\ndescription: short\n---\n") }
            .hasMessageContaining("description")
    }

    @Test
    fun `ends a header at the first line that starts with three dashes, as pi reads it`() {
        val dashes = header("---\nname: a\n---note: b\ndescription: c\n---\n")

        assertThat(dashes.keys).containsExactly("name")
    }

    private companion object {
        const val MAX_NAME = 64
        const val MAX_DESCRIPTION = 1024
        val HEADER = Regex("""\A---\n(.*?)\n---""", RegexOption.DOT_MATCHES_ALL)
        val NAME = Regex("""[a-z0-9]+(?:-[a-z0-9]+)*""")
    }
}

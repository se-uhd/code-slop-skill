package de.seuhd.codeslop.cli.review

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.io.PrintStream

/** Compares two versions of `gradle/verification-metadata.xml` element by element (ADR 009). */
class VerificationMetadataTest {
    private fun file(
        configuration: String,
        vararg components: String
    ) = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n" +
        "<verification-metadata xmlns=\"https://schema.gradle.org/dependency-verification\">\n" +
        "   <configuration>\n      <verify-metadata>false</verify-metadata>\n$configuration   </configuration>\n" +
        components.joinToString("", "   <components>\n", "   </components>\n") +
        "</verification-metadata>\n"

    private fun moves(
        old: String,
        new: String
    ): Boolean = checkNotNull(VerificationMetadata.parse(old)).moves(checkNotNull(VerificationMetadata.parse(new)))

    @Test
    fun `accepts a later version of a component of code-slop, and another layout of the same elements`() {
        assertThat(moves(file("", REV3), file("", REV4))).isTrue()
        assertThat(moves(file("", REV3), file("", REV3, REV4))).isTrue()
        assertThat(moves(file("", REV3, REV4), file("", REV4))).isTrue()
        assertThat(moves(file("", REV3), file("", REV3).replace("\n", "\n\n").replace("   ", "\t"))).isTrue()
    }

    @Test
    fun `refuses a change of the rest of the file, also of an empty element or of a text`() {
        val guava = component("guava", "33.0", group = "com.google.guava")

        assertThat(moves(file("", REV3), file("", REV4, guava))).isFalse()
        assertThat(moves(file("", REV3), file("      <trusted-artifacts/>\n", REV4))).isFalse()
        assertThat(moves(file("", REV3), file("", REV4).replace(">false<", ">true<"))).isFalse()
    }

    @Test
    fun `refuses an earlier or an equal version, a removed component, a new name, and a changed checksum`() {
        val detekt = component("code-slop-detekt", "2026-12_rev3")

        assertThat(moves(file("", REV4), file("", REV3))).isFalse()
        assertThat(moves(file("", REV3), file("", component("code-slop-models", "2026-12_rev03", "b")))).isFalse()
        assertThat(moves(file("", REV3, detekt), file("", REV3))).isFalse()
        assertThat(moves(file("", REV3), file("", REV3, detekt))).isFalse()
        assertThat(moves(file("", REV3), file("", component("code-slop-models", "2026-12_rev3", "b")))).isFalse()
    }

    @Test
    fun `refuses two components with the same name and version in either file`() {
        val copy = component("code-slop-models", "2026-12_rev3", "c")
        val later = component("code-slop-models", "2026-12_rev4", "c")

        assertThat(moves(file("", REV3, copy), file("", REV4))).isFalse()
        assertThat(moves(file("", REV3), file("", REV3, copy, REV4))).isFalse()
        assertThat(moves(file("", REV3), file("", copy, REV3, REV4))).isFalse()
        assertThat(moves(file("", REV3), file("", REV4, later))).isFalse()
    }

    @Test
    fun `refuses an added component with an element that Gradle does not write in a component`() {
        val trust =
            "<configuration><trusted-artifacts><trust file=\".*\" regex=\"true\"/></trusted-artifacts>" +
                "</configuration>"

        assertThat(moves(file("", REV3), file("", REV4.replace("</artifact>", "</artifact>$trust")))).isFalse()
        assertThat(moves(file("", REV3), file("", REV4.replace("/>", "><also-trust value=\"b\"/></sha256>"))))
            .isTrue()
    }

    @Test
    fun `keeps a component of code-slop outside the list of components in the rest of the file`() {
        assertThat(moves(file(REV3, REV3), file(REV4, REV4))).isFalse()
    }

    @Test
    fun `refuses a change before the root element or of the XML declaration`() {
        val declaration = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
        val changed = { text: String -> file("", REV4).replace(declaration, text) }

        assertThat(moves(file("", REV3), changed("$declaration\n<!-- trust -->"))).isFalse()
        assertThat(moves(file("", REV3), changed(declaration.replace("UTF-8", "ISO-8859-1")))).isFalse()
        assertThat(moves(file("", REV3), changed(declaration.replace("1.0", "1.1")))).isFalse()
        assertThat(moves(file("", REV3), changed(declaration.replace("?>", " standalone=\"yes\"?>")))).isFalse()
    }

    @Test
    fun `does not read a text with a reference in the text of an element, and accepts one in an attribute`() {
        val trust = "      <trusted-artifacts><trust group=\"a>b &amp; c\"/></trusted-artifacts>\n"

        val quoted = { component: String ->
            file("      <trusted-artifacts><trust group='x'/></trusted-artifacts>\n", component)
                .replace("<configuration>", "<configuration><!-- the file's trust --><?gradle a'b?><![CDATA[c'&d]]>")
        }
        val long = quoted(REV4).replace("<configuration>", "<configuration${" ".repeat(LONG)}>")

        assertThat(VerificationMetadata.parse(file("", REV3).replace(">false<", ">fals&#x65;<"))).isNull()
        assertThat(moves(file(trust, REV3), file(trust, REV4))).isTrue()
        assertThat(moves(quoted(REV3), quoted(REV4))).isTrue()
        assertThat(moves(quoted(REV3), long)).isTrue()
        assertThat(VerificationMetadata.parse(quoted(REV3).replace(">false<", ">fals&#x65;<"))).isNull()
    }

    @Test
    fun `does not read a text that is not well-formed or that declares a document type, and does not write an error`() {
        val standardError = System.err
        val written = ByteArrayOutputStream()
        System.setErr(PrintStream(written, true, Charsets.UTF_8))
        try {
            assertThat(VerificationMetadata.parse("<verification-metadata>")).isNull()
            assertThat(VerificationMetadata.parse("<!DOCTYPE v [<!ENTITY e \"a\">]><verification-metadata/>")).isNull()
        } finally {
            System.setErr(standardError)
        }

        assertThat(written.toString(Charsets.UTF_8)).isEmpty()
    }

    private companion object {
        val REV3 = component("code-slop-models", "2026-12_rev3")
        val REV4 = component("code-slop-models", "2026-12_rev4", "b")
        const val LONG = 1_000_000

        fun component(
            name: String,
            version: String,
            checksum: String = "a",
            group: String = "de.seuhd.codeslop"
        ) = "      <component group=\"$group\" name=\"$name\" version=\"$version\">\n" +
            "         <artifact name=\"$name-$version.jar\">\n" +
            "            <sha256 value=\"$checksum\" origin=\"Generated by Gradle\"/>\n" +
            "         </artifact>\n      </component>\n"
    }
}

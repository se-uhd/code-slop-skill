package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.Cli
import de.seuhd.codeslop.cli.vendor.JarPin
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

/** The jar that the commit of a remote pins, in the data directory of mise, for the check of a push (ADR 016). */
class PinnedJarTest {
    @TempDir
    lateinit var work: Path

    private val reviews by lazy { Reviews(work) }
    private val data by lazy { work.resolve("mise") }

    private fun install(version: String): Path {
        val jar = data.resolve("installs/http-code-slop-cli/$version/code-slop-cli-$version.jar")
        Files.createDirectories(jar.parent)
        return Files.writeString(jar, "jar $version")
    }

    private fun pin(
        version: String,
        checksum: String
    ) = "[tools]\n\"http:code-slop-cli\" = { version = \"$version\", checksum = \"sha256:$checksum\" }\n"

    @Test
    fun `reads the pin of a commit and finds its jar only with the checksum of the pin`() {
        val jar = install("2027-01")
        val pinned = reviews.commit("mise.toml", pin("2027-01", JarPin.sha256(jar)))
        val other = reviews.commit("mise.toml", pin("2027-01", "0".repeat(64)))
        val jars = PinnedJar(reviews.root, mapOf("MISE_DATA_DIR" to data.toString()))

        val pin = jars.at(pinned)

        assertThat(pin).isEqualTo(PinnedJar.Pin("2027-01", JarPin.sha256(jar)))
        assertThat(jars.jar(checkNotNull(pin))).isEqualTo(jar)
        assertThat(jars.jar(checkNotNull(jars.at(other)))).isNull()
        assertThat(jars.at("$pinned^")).isNull()
    }

    @Test
    fun `reads a pin of a version alone, which needs no checksum`() {
        val jar = install("2027-02")
        val commit = reviews.commit(".mise.toml", "[tools]\n\"http:code-slop-cli\" = \"2027-02\"\n")

        val pin = PinnedJar(reviews.root, mapOf("XDG_DATA_HOME" to work.toString())).at(commit)

        assertThat(pin).isEqualTo(PinnedJar.Pin("2027-02", null))
        assertThat(PinnedJar(reviews.root, mapOf("XDG_DATA_HOME" to work.toString())).jar(checkNotNull(pin)))
            .isEqualTo(jar)
    }

    @Test
    fun `runs the check itself only for a pin of its version and its checksum, and for a release with check-review`() {
        val running = install("running")
        val jars = PinnedJar(reviews.root, emptyMap(), running)

        assertThat(jars.runs(PinnedJar.Pin(Cli.VERSION, JarPin.sha256(running)))).isTrue()
        assertThat(jars.runs(PinnedJar.Pin(Cli.VERSION, "0".repeat(64)))).isFalse()
        assertThat(jars.runs(PinnedJar.Pin("2027-01", JarPin.sha256(running)))).isFalse()
        assertThat(
            listOf("2026-12_rev2", "2026-12_rev3", "2026-12_rev4", "2027-01").map {
                PinnedJar.checks(PinnedJar.Pin(it, null))
            }
        ).containsExactly(false, false, true, true)
    }

    @Test
    fun `takes the latest release with check-review of the ref and the default branch, and this jar for no pin`() {
        val plain = reviews.head()
        val old = reviews.commit("mise.toml", pin("2026-12_rev3", "3".repeat(64)))
        val newer = reviews.commit("mise.toml", pin("2027-01", "4".repeat(64)))
        val jars = PinnedJar(reviews.root, emptyMap())

        assertThat(listOf(listOf(old, newer), listOf(newer, old)).map { jars.stricter(it)?.version })
            .containsOnly("2027-01")
        assertThat(jars.stricter(listOf(old, plain))).isNull()
        assertThat(jars.stricter(listOf(old))?.version).isEqualTo("2026-12_rev3")
    }
}

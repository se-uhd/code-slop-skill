package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.util.BuildVersion
import de.seuhd.codeslop.cli.util.sha256
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

/** The jar that a commit on the remote pins, found in the mise data directory, for the push check (ADR 009). */
class PinnedJarTest {
    @TempDir
    lateinit var work: Path

    private val reviews by lazy { Reviews(work) }
    private val data by lazy { work.resolve("mise") }

    private fun install(
        version: String,
        dir: Path = data
    ): Path {
        val jar = dir.resolve("installs/http-code-slop-cli/$version/code-slop-cli-$version.jar")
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
        val pinned = reviews.commit("mise.toml", pin("2027-01", sha256(jar)))
        val other = reviews.commit("mise.toml", pin("2027-01", "0".repeat(64)))
        val jars = PinnedJar(reviews.root, mapOf("MISE_DATA_DIR" to data.toString()))

        val pin = jars.at(pinned)

        assertThat(pin).isEqualTo(PinnedJar.Pin("2027-01", sha256(jar)))
        assertThat(jars.jar(checkNotNull(pin))).isEqualTo(jar)
        assertThat(jars.jar(checkNotNull(jars.at(other)))).isNull()
        assertThat(jars.at("$pinned^")).isNull()
    }

    @Test
    fun `reads the pin of a file with CRLF line endings`() {
        val commit = reviews.commit("mise.toml", "[tools]\r\n\"http:code-slop-cli\" = \"2099-01\"\r\n")

        assertThat(PinnedJar(reviews.root).at(commit)).isEqualTo(PinnedJar.Pin("2099-01", null))
    }

    @Test
    fun `reads the pin in the folder of code-slop`() {
        val commit = reviews.commit(".config/code-slop/mise.toml", pin("2027-01", "0".repeat(64)))

        assertThat(PinnedJar(reviews.root).at(commit)).isEqualTo(PinnedJar.Pin("2027-01", "0".repeat(64)))
    }

    @Test
    fun `reads a pin of a version alone, which does not need a checksum`() {
        val jar = install("2027-02")
        val commit = reviews.commit(".mise.toml", "[tools]\n\"http:code-slop-cli\" = \"2027-02\"\n")

        val pin = PinnedJar(reviews.root, mapOf("XDG_DATA_HOME" to work.toString())).at(commit)

        assertThat(pin).isEqualTo(PinnedJar.Pin("2027-02", null))
        assertThat(PinnedJar(reviews.root, mapOf("XDG_DATA_HOME" to work.toString())).jar(checkNotNull(pin)))
            .isEqualTo(jar)
    }

    @Test
    fun `runs the check itself only for a pin of its version and its checksum, or of its version alone`() {
        val running = install("running")
        val jars = PinnedJar(reviews.root, emptyMap(), running)

        assertThat(jars.runs(PinnedJar.Pin(BuildVersion.CURRENT, sha256(running)))).isTrue()
        assertThat(jars.runs(PinnedJar.Pin(BuildVersion.CURRENT, null))).isTrue()
        assertThat(jars.runs(PinnedJar.Pin(BuildVersion.CURRENT, "0".repeat(64)))).isFalse()
        assertThat(jars.runs(PinnedJar.Pin("2027-01", sha256(running)))).isFalse()
    }

    @Test
    fun `takes the latest release of the ref and the default branch, also an old one, and this jar for no pin`() {
        val plain = reviews.head()
        val old = reviews.commit("mise.toml", pin("2026-12_rev3", "3".repeat(64)))
        val newer = reviews.commit("mise.toml", pin("2027-01", "4".repeat(64)))
        val jars = PinnedJar(reviews.root, emptyMap())

        assertThat(listOf(listOf(old, newer), listOf(newer, old)).map { jars.stricter(it)?.version })
            .containsOnly("2027-01")
        assertThat(jars.stricter(listOf(plain))).isNull()
        assertThat(jars.stricter(listOf(plain, old))).isNull()
        assertThat(jars.stricter(listOf(old))?.version).isEqualTo("2026-12_rev3")
    }

    @Test
    fun `takes the later of two releases with a push check in either order`() {
        val earlier = reviews.commit("mise.toml", pin("2099-01", "5".repeat(64)))
        val later = reviews.commit("mise.toml", pin("2099-02", "6".repeat(64)))
        val jars = PinnedJar(reviews.root, emptyMap())

        assertThat(listOf(listOf(earlier, later), listOf(later, earlier)).map { jars.stricter(it)?.version })
            .containsExactly("2099-02", "2099-02")
    }

    @Test
    fun `finds the jar in the data directory of mise below LOCALAPPDATA or HOME`() {
        val local = install("2099-03", work.resolve("local/mise"))
        val home = install("2099-04", work.resolve("home/.local/share/mise"))
        val windows = PinnedJar(reviews.root, mapOf("LOCALAPPDATA" to work.resolve("local").toString()))
        val unix = PinnedJar(reviews.root, mapOf("HOME" to work.resolve("home").toString()))

        assertThat(windows.jar(PinnedJar.Pin("2099-03", null))).isEqualTo(local)
        assertThat(unix.jar(PinnedJar.Pin("2099-04", null))).isEqualTo(home)
    }

    @Test
    fun `finds no jar for a version that leads out of the data directory of mise`() {
        install("2099-06")
        Files.writeString(work.resolve("code-slop-cli-2099-06.jar"), "jar of the repository")

        val jars = PinnedJar(reviews.root, mapOf("MISE_DATA_DIR" to data.toString()))

        assertThat(jars.jar(PinnedJar.Pin("../../..", null))).isNull()
    }

    @Test
    fun `does not find a jar in the folder of a version that does not hold a jar of code-slop-cli`() {
        val dir = Files.createDirectories(data.resolve("installs/http-code-slop-cli/2099-05"))
        Files.writeString(dir.resolve("code-slop-cli-2099-05.jar.part"), "part")
        Files.writeString(dir.resolve("other.jar"), "other")

        val jar = PinnedJar(reviews.root, mapOf("MISE_DATA_DIR" to data.toString())).jar(PinnedJar.Pin("2099-05", null))

        assertThat(jar).isNull()
    }
}

package de.seuhd.codeslop.cli.vendor

import de.seuhd.codeslop.cli.check.Violation
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest

/**
 * Compares the jar of code-slop that runs with the pin of `http:code-slop-cli` in `mise.toml`. mise checks the checksum
 * only when it installs a version, so a jar that stays installed after the pin changed would differ from the jar that
 * Gradle resolves. A checksum never changes without a new version (`docs/release.md`).
 *
 * @param jar the jar that runs, or null when the classes come from a directory, as in the tests of code-slop
 */
class JarPin(
    private val root: Path,
    private val jar: Path? = running()
) {
    /** The violations of the running jar against the pin, or none when the repository pins no jar or none runs. */
    fun violations(version: String): List<Violation> {
        val running = jar?.takeIf { Files.isRegularFile(it) }
        val pin = pin()
        if (running == null || pin == null) return emptyList()
        val actual = sha256(running)
        val message =
            when {
                pin.version != version -> {
                    "pins code-slop ${pin.version}, but code-slop $version runs. Run `mise install`."
                }

                pin.checksum != null && pin.checksum != actual -> {
                    "pins sha256:${pin.checksum}, but the jar $running has sha256:$actual. Reinstall it with " +
                        "`mise uninstall http:code-slop-cli@${pin.version} && mise install`."
                }

                else -> {
                    null
                }
            }
        return listOfNotNull(message?.let { Violation(MISE, null, it) })
    }

    private fun pin(): Pin? {
        val file = root.resolve(MISE).takeIf { Files.isRegularFile(it) } ?: return null
        return Files.readAllLines(file).firstNotNullOfOrNull { line ->
            ENTRY.find(line)?.let { entry ->
                val version = VERSION.find(entry.groupValues[1])?.groupValues?.get(1) ?: return@let null
                Pin(version, CHECKSUM.find(entry.groupValues[1])?.groupValues?.get(1))
            }
        }
    }

    private data class Pin(
        val version: String,
        val checksum: String?
    )

    companion object {
        private const val MISE = "mise.toml"
        private val ENTRY = Regex("""^\s*["']http:code-slop-cli["']\s*=\s*\{(.*)}""")
        private val VERSION = Regex("""\bversion\s*=\s*["']([^"']+)["']""")
        private val CHECKSUM = Regex("""\bchecksum\s*=\s*["']sha256:([0-9a-f]{64})["']""")

        /** The jar that holds this class, or null when the class comes from a directory. */
        fun running(): Path? =
            runCatching {
                Path.of(
                    JarPin::class.java.protectionDomain.codeSource.location
                        .toURI()
                )
            }.getOrNull()
                ?.takeIf { it.toString().endsWith(".jar") }

        /** The SHA-256 of [file] in hex. */
        fun sha256(file: Path): String =
            MessageDigest
                .getInstance("SHA-256")
                .digest(Files.readAllBytes(file))
                .joinToString("") { "%02x".format(it) }
    }
}

package de.seuhd.codeslop.cli.vendor

import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.config.Toml
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest

/**
 * Compares the jar of code-slop that runs with the pin of `http:code-slop-cli` in the first mise configuration of the
 * root that pins it, in the order in which the runner `code-slop.sh` reads the files. mise checks the checksum only
 * when it installs a version, so a jar that stays installed after the pin changed would differ from the jar that Gradle
 * resolves. A checksum never changes without a new version (`docs/release.md`).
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
        val pin = running?.let { CONFIGS.asSequence().mapNotNull(::pin).firstOrNull() }
        if (running == null || pin == null) return emptyList()
        val actual = sha256(running)
        val message =
            when {
                pin.problem != null -> {
                    "cannot be read, so the pin of code-slop is unknown: ${pin.problem}"
                }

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
        return listOfNotNull(message?.let { Violation(pin.file, null, it) })
    }

    private fun pin(config: String): Pin? {
        val file = root.resolve(config).takeIf { Files.isRegularFile(it) } ?: return null
        return try {
            pin(config, Toml.parse(Files.readString(file))["tools"] as? Map<*, *>)
        } catch (e: Toml.TomlException) {
            Pin(config, problem = e.message)
        }
    }

    private fun pin(
        config: String,
        tools: Map<*, *>?
    ): Pin? =
        when (val entry = tools?.get(TOOL)) {
            is String -> Pin(config, entry)
            is Map<*, *> -> (entry["version"] as? String)?.let { Pin(config, it, checksum(entry["checksum"])) }
            else -> null
        }

    private fun checksum(value: Any?): String? =
        (value as? String)?.let { CHECKSUM.matchEntire(it)?.groupValues?.get(1) }

    private class Pin(
        val file: String,
        val version: String? = null,
        val checksum: String? = null,
        val problem: String? = null
    )

    companion object {
        private val CONFIGS =
            listOf(
                "mise.toml",
                ".mise.toml",
                "mise/config.toml",
                ".mise/config.toml",
                ".config/mise.toml",
                ".config/mise/config.toml"
            )
        private const val TOOL = "http:code-slop-cli"
        private val CHECKSUM = Regex("""sha256:([0-9a-f]{64})""")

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

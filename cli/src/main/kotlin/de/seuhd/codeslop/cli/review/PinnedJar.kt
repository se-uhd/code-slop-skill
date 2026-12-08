package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.Cli
import de.seuhd.codeslop.cli.checks.markdown.Versions
import de.seuhd.codeslop.cli.config.Toml
import de.seuhd.codeslop.cli.util.Git
import de.seuhd.codeslop.cli.vendor.JarPin
import java.nio.file.Files
import java.nio.file.Path

/**
 * The jar of code-slop that a commit pins in its mise configuration, in the data directory of mise, as the runner
 * `code-slop.sh` finds it. The check of a push runs the jar of the commit of the remote, so that a pushed commit cannot
 * change the check of its own push (ADR 016).
 */
class PinnedJar(
    private val root: Path,
    private val env: Map<String, String> = System.getenv(),
    private val running: Path? = running()
) {
    /** A pin: the version and the SHA-256 of the jar, or no checksum. */
    data class Pin(
        val version: String,
        val checksum: String?
    )

    /** The pin of the first mise configuration of [commit] that pins `http:code-slop-cli`, or null. */
    fun at(commit: String): Pin? =
        CONFIGS.firstNotNullOfOrNull { config ->
            val text = Git.exec(root, listOf("show", "$commit:$config"))?.takeIf { it.code == 0 }?.text
            val tools = text?.let { runCatching { Toml.parse(it)["tools"] as? Map<*, *> }.getOrNull() }
            when (val entry = tools?.get(TOOL)) {
                is String -> {
                    Pin(entry, null)
                }

                is Map<*, *> -> {
                    (entry["version"] as? String)?.let {
                        Pin(
                            it,
                            CHECKSUM.matchEntire((entry["checksum"] as? String).orEmpty())?.groupValues?.get(1)
                        )
                    }
                }

                else -> {
                    null
                }
            }
        }

    /** Whether [pin] names the running jar: its version, and its SHA-256 where the pin and the jar have one. */
    fun runs(pin: Pin): Boolean =
        pin.version == Cli.VERSION &&
            (pin.checksum == null || running == null || JarPin.sha256(running) == pin.checksum)

    /**
     * The pin with the strictest check of [commits]: the latest release with `check-review`, where a commit without a
     * pin stands for this jar (null), or the latest pin when no release has the command.
     */
    fun stricter(commits: List<String>): Pin? {
        val pins = commits.map(::at)
        return pins
            .filter { it == null || checks(it) }
            .ifEmpty { pins }
            .reduceOrNull { a, b ->
                if ((Versions.compare(b?.version ?: Cli.VERSION, a?.version ?: Cli.VERSION) ?: 0) >
                    0
                ) {
                    b
                } else {
                    a
                }
            }
    }

    /** The installed jar of [pin] whose SHA-256 matches the pin, or null. */
    fun jar(pin: Pin): Path? =
        dataDirs()
            .map { it.resolve("installs/http-code-slop-cli/${pin.version}") }
            .filter { Files.isDirectory(it) }
            .flatMap { dir ->
                Files.list(dir).use { files ->
                    files
                        .filter {
                            it.fileName.toString().startsWith("code-slop-cli") &&
                                it.toString().endsWith(".jar")
                        }.toList()
                }
            }.firstOrNull { jar -> pin.checksum == null || JarPin.sha256(jar) == pin.checksum }

    // External: https://mise.jdx.dev/directories.html the data directories of mise, in the order of the runner
    private fun dataDirs(): List<Path> =
        listOfNotNull(
            env["MISE_DATA_DIR"],
            env["XDG_DATA_HOME"]?.let { "$it/mise" },
            env["LOCALAPPDATA"]?.let { "$it/mise" },
            "${env["HOME"] ?: "/nonexistent"}/.local/share/mise"
        ).filter { it.isNotBlank() }.map { Path.of(it) }

    companion object {
        /** The first release of code-slop with `check-review`, before which a pin checks no push. */
        const val FIRST_CHECK_REVIEW = "2026-12_rev4"

        /** Whether the release of [pin] has `check-review`, which an unknown order of versions assumes. */
        fun checks(pin: Pin): Boolean = (Versions.compare(pin.version, FIRST_CHECK_REVIEW) ?: 0) >= 0

        private fun running(): Path? =
            runCatching {
                Path.of(
                    PinnedJar::class.java.protectionDomain.codeSource.location
                        .toURI()
                )
            }.getOrNull()
                ?.takeIf { Files.isRegularFile(it) }

        private const val TOOL = "http:code-slop-cli"
        private val CHECKSUM = Regex("""sha256:([0-9a-f]{64})""")
        private val CONFIGS =
            listOf(
                "mise.toml",
                ".mise.toml",
                "mise/config.toml",
                ".mise/config.toml",
                ".config/mise.toml",
                ".config/mise/config.toml"
            )
    }
}

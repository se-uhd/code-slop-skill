package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.checks.markdown.Versions
import de.seuhd.codeslop.cli.config.Toml
import de.seuhd.codeslop.cli.util.BuildVersion
import de.seuhd.codeslop.cli.util.Git
import de.seuhd.codeslop.cli.util.sha256
import java.nio.file.Files
import java.nio.file.Path

/**
 * The code-slop jar that a commit pins in its mise configuration, found in the mise data directory the way the wrapper
 * script `run-code-slop.sh` finds it. The push check runs the jar that the remote commit pins, so that a pushed commit
 * cannot change the check of its own push (ADR 009).
 */
class PinnedJar(
    private val root: Path,
    private val env: Map<String, String> = System.getenv(),
    private val running: Path? = running()
) {
    /** A pin: the version of the jar, and its SHA-256 when the pin has a checksum. */
    data class Pin(
        val version: String,
        val checksum: String?
    )

    /** The pin of the first mise configuration of [commit] that pins `http:code-slop-cli`, or null. */
    fun at(commit: String): Pin? =
        CONFIGS.firstNotNullOfOrNull { config ->
            val text = Git.exec(root, listOf("show", "$commit:$config"))?.takeIf { it.code == 0 }?.content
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

    /** Whether [pin] names the running jar: its version, and its SHA-256 when both the pin and the jar have one. */
    fun runs(pin: Pin): Boolean =
        pin.version == BuildVersion.CURRENT &&
            (pin.checksum == null || running == null || sha256(running) == pin.checksum)

    /** The pin among [commits] with the latest release, where a commit without a pin stands for this jar (null). */
    fun stricter(commits: List<String>): Pin? =
        commits
            .map(::at)
            .reduceOrNull { a, b ->
                if ((Versions.compare(b?.version ?: BuildVersion.CURRENT, a?.version ?: BuildVersion.CURRENT) ?: 0) >
                    0
                ) {
                    b
                } else {
                    a
                }
            }

    /** The installed jar of [pin] that matches its checksum, if it has one, or null, also for a version with `..`. */
    fun jar(pin: Pin): Path? =
        dataDirs()
            .map { it.resolve("installs/http-code-slop-cli/${pin.version}") }
            .filter { ".." !in pin.version && Files.isDirectory(it) }
            .flatMap { dir ->
                Files.list(dir).use { files ->
                    files
                        .filter {
                            it.fileName.toString().startsWith("code-slop-cli") &&
                                it.toString().endsWith(".jar")
                        }.toList()
                }
            }.firstOrNull { jar -> pin.checksum == null || sha256(jar) == pin.checksum }

    // External: https://mise.jdx.dev/directories.html the mise data directories in the order of run-code-slop.sh
    private fun dataDirs(): List<Path> =
        listOfNotNull(
            env["MISE_DATA_DIR"],
            env["XDG_DATA_HOME"]?.let { "$it/mise" },
            env["LOCALAPPDATA"]?.let { "$it/mise" },
            "${env["HOME"] ?: "/nonexistent"}/.local/share/mise"
        ).filter { it.isNotBlank() }.map { Path.of(it) }

    companion object {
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
                ".config/mise/config.toml",
                ".config/code-slop/mise.toml"
            )
    }
}

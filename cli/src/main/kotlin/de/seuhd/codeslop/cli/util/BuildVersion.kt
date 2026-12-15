package de.seuhd.codeslop.cli.util

/** The version of this CLI build. */
object BuildVersion {
    /** The version from the jar manifest, or `development` outside a jar, such as when the build runs the tests. */
    val CURRENT: String = BuildVersion::class.java.`package`?.implementationVersion ?: "development"
}

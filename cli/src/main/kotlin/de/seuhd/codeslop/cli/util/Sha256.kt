package de.seuhd.codeslop.cli.util

import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest

/** The SHA-256 of the UTF-8 bytes of [text], in lowercase hex. */
fun sha256(text: String): String = sha256(text.toByteArray())

/** The SHA-256 of the bytes of [file], in lowercase hex. */
fun sha256(file: Path): String = sha256(Files.readAllBytes(file))

/** The SHA-256 of [bytes], in lowercase hex. */
fun sha256(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

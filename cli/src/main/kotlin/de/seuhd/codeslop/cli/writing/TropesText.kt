package de.seuhd.codeslop.cli.writing

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.file.Files
import java.nio.file.Path

/**
 * Checks the structure of the trope catalog with the same white space and line starts as `fetch_tropes.py` in
 * ai-slop, so that both accept the same texts. It also reads the local copies that `code-slop tropes --file` names, and
 * checks them as it checks a download.
 */
object TropesText {
    /** The reason for a text that [looksLikeCatalog] rejects. */
    const val STRUCTURE = "has no valid catalog (expected an H1 and at least ${Tropes.MIN_HEADINGS} trope headings)"

    // External: https://docs.python.org/3/library/stdtypes.html#str.isspace the characters that Python and
    // fetch_tropes.py count as white space
    private const val SPACE =
        "\t\n\u000b\u000c\r\u001c\u001d\u001e\u001f \u0085        " +
            "         　"
    private const val HEADING = "## "

    /** Whether [text] has the structure of the catalog: a Markdown title first and at least five trope headings. */
    fun looksLikeCatalog(text: String?): Boolean =
        text != null && trimStart(text).startsWith("# ") && headings(text) >= Tropes.MIN_HEADINGS

    /** The number of lines in [text], split at `\n` only, that start with `## ` and a character other than space. */
    fun headings(text: String): Int =
        text.split('\n').count { line ->
            line.startsWith(HEADING) && line.length > HEADING.length && !isSpace(line[HEADING.length])
        }

    /** Whether [text] holds only characters that Python counts as white space. */
    fun isBlank(text: String): Boolean = text.all(::isSpace)

    /** [text] without the leading characters that Python counts as white space. */
    fun trimStart(text: String): String = text.trimStart(::isSpace)

    private fun isSpace(char: Char): Boolean = char in SPACE

    /**
     * The catalog in the local [files], concatenated in the given order, checked as a download, and decoded as UTF-8.
     * [Tropes.describe] then gives the hash of the bytes in the files. The message of a failure names the files and
     * the reason.
     */
    fun read(files: List<Path>): Result<String> {
        val bytes = ByteArrayOutputStream()
        val unreadable =
            files.asSequence().takeWhile { bytes.size() <= Tropes.MAX_BYTES }.firstNotNullOfOrNull { file ->
                runCatching { Files.newInputStream(file).use { bytes.write(it.readNBytes(Tropes.MAX_BYTES + 1)) } }
                    .exceptionOrNull()
                    ?.let { IOException("cannot read $file (${it.javaClass.simpleName}: ${it.message})", it) }
            }
        val text = if (bytes.size() > Tropes.MAX_BYTES) null else utf8(bytes.toByteArray())
        val problem =
            when {
                bytes.size() > Tropes.MAX_BYTES -> "exceeds ${Tropes.MAX_BYTES} bytes"
                text == null -> "is not valid UTF-8"
                isBlank(text) -> "is empty"
                !looksLikeCatalog(text) -> STRUCTURE
                else -> null
            }
        return when {
            unreadable != null -> {
                Result.failure(unreadable)
            }

            text == null || problem != null -> {
                Result.failure(IOException("the local copy ${files.joinToString()} $problem"))
            }

            else -> {
                Result.success(text)
            }
        }
    }

    private fun utf8(bytes: ByteArray): String? =
        try {
            Charsets.UTF_8
                .newDecoder()
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        } catch (_: CharacterCodingException) {
            null
        }
}

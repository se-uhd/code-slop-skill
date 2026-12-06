package de.seuhd.codeslop.cli.writing

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.file.Files
import java.nio.file.Path

/**
 * The structure check of the trope catalog, with the white space and the line starts of `fetch_tropes.py` of ai-slop,
 * so that both accept the same texts. It also reads the local copies of `code-slop tropes --file` with the checks of a
 * download.
 */
object TropesText {
    /** The reason of a text that [looksLikeCatalog] refuses. */
    const val STRUCTURE = "has no valid catalog (expected an H1 and at least ${Tropes.MIN_HEADINGS} trope headings)"

    // External: https://docs.python.org/3/library/stdtypes.html#str.isspace the white space of fetch_tropes.py
    private const val SPACE =
        "\t\n\u000b\u000c\r\u001c\u001d\u001e\u001f \u0085        " +
            "         　"
    private const val HEADING = "## "

    /** Whether [text] is structured like the catalog: a Markdown title first and at least five trope headings. */
    fun looksLikeCatalog(text: String?): Boolean =
        text != null && trimStart(text).startsWith("# ") && headings(text) >= Tropes.MIN_HEADINGS

    /** The count of the lines of [text], split at `\n` only, that open with `## ` and a character, not a space. */
    fun headings(text: String): Int =
        text.split('\n').count { line ->
            line.startsWith(HEADING) && line.length > HEADING.length && !isSpace(line[HEADING.length])
        }

    /** Whether [text] holds nothing but the white space of Python. */
    fun isBlank(text: String): Boolean = text.all(::isSpace)

    /** [text] without the white space of Python at its start. */
    fun trimStart(text: String): String = text.trimStart(::isSpace)

    private fun isSpace(char: Char): Boolean = char in SPACE

    /**
     * The catalog in the local [files], concatenated in the order given, with the checks of a download and as UTF-8, so
     * that [Tropes.describe] gives the hash of the bytes of the files. The message of a failure names the files and the
     * reason.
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

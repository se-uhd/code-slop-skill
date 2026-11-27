package de.seuhd.codeslop.cli.checks.commit

/**
 * Checks one commit message against a [CommitFormat]. The rules and their messages are those of
 * `scripts/check-commit-message.sh` in coffee-kitty and campus-coffee-consumption, which this class replaces.
 */
class CommitMessage(
    private val format: CommitFormat
) {
    /**
     * Returns the violations of [text], without a label.
     *
     * @param fromFile whether [text] is a message file that Git has not cleaned up yet, which still holds the comment
     *   lines and the diff below the scissors line of `git commit --verbose`
     */
    fun check(
        text: String,
        fromFile: Boolean
    ): List<String> {
        val lines = lines(text, fromFile)
        return if (lines.isEmpty()) listOf("the message is empty") else subject(lines[0]) + structure(lines)
    }

    private fun subject(subject: String): List<String> {
        val violations = mutableListOf<String>()
        if (!format.subject.containsMatchIn(subject)) {
            violations += "the subject '$subject' must have the form 'type(scope): description' with a type of " +
                format.typeList
        }
        val length = subject.characters()
        val max = format.maxSubject
        if (length > max) violations += "the subject has $length characters, more than $max"
        if (subject.endsWith(".")) violations += "the subject ends with a period"
        return violations
    }

    private fun structure(lines: List<String>): List<String> =
        if (lines.size < MIN_LINES || lines[1].isNotEmpty()) {
            listOf("a blank line and at least one bullet must follow the subject")
        } else {
            body(lines.subList(BODY_START, endOfBody(lines)))
        }

    private fun body(body: List<String>): List<String> {
        val violations = mutableListOf<String>()
        var bullets = 0
        var bulletLines = 0
        body.forEachIndexed { index, line ->
            val number = index + BODY_START + 1
            when {
                BULLET.containsMatchIn(line) -> {
                    bullets++
                    bulletLines = 1
                }

                CONTINUATION.containsMatchIn(line) && bullets > 0 -> {
                    bulletLines++
                    if (bulletLines == format.maxBulletLines + 1) {
                        violations += "bullet $bullets has more than ${format.maxBulletLines} lines"
                    }
                }

                else -> {
                    violations += "line $number is neither a bullet ('- ') nor its continuation (two spaces): '$line'"
                }
            }
            val length = line.characters()
            if (length >
                format.maxLine
            ) {
                violations += "line $number has $length characters, more than ${format.maxLine}"
            }
        }
        if (bullets == 0) violations += "the body has no bullet"
        if (bullets > format.maxBullets) violations += "the body has $bullets bullets, more than ${format.maxBullets}"
        return violations
    }

    /** The trailers, such as `Co-Authored-By`, form the last paragraph after a blank line. */
    private fun endOfBody(lines: List<String>): Int {
        var start = lines.size
        while (start > BODY_START && lines[start - 1].isNotEmpty()) start--
        val trailers = start > BODY_START && lines.subList(start, lines.size).all { TRAILER.containsMatchIn(it) }
        return if (trailers) start - 1 else lines.size
    }

    private fun lines(
        text: String,
        fromFile: Boolean
    ): List<String> {
        val raw = text.split('\n').let { if (it.last().isEmpty()) it.dropLast(1) else it }
        val kept =
            if (fromFile) {
                raw.map { it.removeSuffix("\r") }.takeWhile { !SCISSORS.matches(it) }.filterNot { it.startsWith("#") }
            } else {
                raw.map { it.removeSuffix("\r") }
            }
        return kept.map { it.trimEnd(*SPACE) }.dropLastWhile { it.isEmpty() }
    }

    private fun String.characters(): Int = codePointCount(0, length)

    private companion object {
        const val BODY_START = 2
        const val MIN_LINES = 3
        val BULLET = Regex("^- [^ ]")
        val CONTINUATION = Regex("^ {2}[^ ]")
        val TRAILER = Regex("^[A-Za-z][A-Za-z0-9-]*: .+", RegexOption.DOT_MATCHES_ALL)
        val SCISSORS = Regex("^# -+ >8 -+$")

        /** The characters of the class `[:space:]` of the C.UTF-8 locale that the shell scripts trimmed. */
        val SPACE = charArrayOf(' ', '\t', '\n', '\u000B', '\u000C', '\r')
    }
}

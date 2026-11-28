package de.seuhd.codeslop.cli.checks.commit

import de.seuhd.codeslop.cli.writing.Prose

/**
 * Checks one commit message against a [CommitFormat]. The rules and their messages are those of
 * `scripts/check-commit-message.sh` in coffee-kitty and campus-coffee-consumption, which this class replaces. A body
 * may open with a summary of one sentence, a paragraph that a blank line separates from the bullets.
 */
class CommitMessage(
    private val format: CommitFormat
) {
    /**
     * Returns the violations of [text], without a label.
     *
     * @param fromFile whether [text] is a message file with the comment lines and the diff of `git commit --verbose`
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
                format.typeList + format.scopeList?.let { " and a scope of $it" }.orEmpty()
        }
        val length = subject.characters()
        val max = format.maxSubject
        if (length > max) violations += "the subject has $length characters, more than $max"
        if (subject.endsWith(".")) violations += "the subject ends with a period"
        return violations
    }

    private fun structure(lines: List<String>): List<String> {
        val end = endOfBody(lines)
        return when {
            lines.size < MIN_LINES || lines[1].isNotEmpty() -> {
                listOf(NO_BODY)
            }

            format.trailersAfterSubject && end <= BODY_START -> {
                listOf(NO_BULLET_BEFORE_TRAILERS)
            }

            else -> {
                body(lines.subList(BODY_START, end))
            }
        }
    }

    private fun body(body: List<String>): List<String> {
        val summary =
            if (body.firstOrNull()?.let(::opensSummary) == true) {
                body.takeWhile { it.isNotEmpty() && !BULLET.containsMatchIn(it) }
            } else {
                emptyList()
            }
        if (summary.isEmpty()) return bullets(body, BODY_START, NO_BULLET)
        val rest = body.drop(summary.size)
        val blank = rest.firstOrNull()?.isEmpty() == true
        val gap = if (rest.isNotEmpty() && !blank) listOf(NO_BLANK_AFTER_SUMMARY) else emptyList()
        val start = BODY_START + summary.size + if (blank) 1 else 0
        return summary(summary) + gap + bullets(if (blank) rest.drop(1) else rest, start, NO_BULLET_AFTER_SUMMARY)
    }

    private fun opensSummary(line: String): Boolean =
        line.isNotEmpty() && !line[0].isWhitespace() && line[0] !in MARKERS

    private fun summary(lines: List<String>): List<String> {
        val violations =
            lines.mapIndexedNotNull { index, line -> tooLong(line, index + BODY_START + 1) }.toMutableList()
        val max = format.maxSummaryLines
        if (lines.size > max) violations += "the summary has ${lines.size} lines, more than $max"
        val sentences = Prose.sentences(listOf(Prose.clean(lines, values = false).joinToString(" ")), BODY_START + 1)
        if (sentences.size > 1) violations += "the summary has ${sentences.size} sentences, more than 1"
        val words = sentences.sumOf { it.words.size }
        val maxWords = format.maxSummaryWords
        if (words > maxWords) violations += "the summary has $words words, more than $maxWords"
        if (!lines.last().trimEnd().endsWith(".")) violations += "the summary does not end with a period"
        return violations
    }

    private fun bullets(
        body: List<String>,
        start: Int,
        noBullet: String
    ): List<String> {
        val violations = mutableListOf<String>()
        var bullets = 0
        var bulletLines = 0
        body.forEachIndexed { index, line ->
            val number = index + start + 1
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
            tooLong(line, number)?.let(violations::add)
        }
        if (bullets == 0) violations += noBullet
        if (bullets > format.maxBullets) violations += "the body has $bullets bullets, more than ${format.maxBullets}"
        return violations
    }

    private fun tooLong(
        line: String,
        number: Int
    ): String? {
        val length = line.characters()
        val max = format.maxLine
        return if (length > max) "line $number has $length characters, more than $max" else null
    }

    private fun endOfBody(lines: List<String>): Int {
        val first = if (format.trailersAfterSubject) 1 else BODY_START
        var start = lines.size
        while (start > first && lines[start - 1].isNotEmpty()) start--
        val trailers = start > first && lines.subList(start, lines.size).all { format.trailer.containsMatchIn(it) }
        return if (trailers) start - 1 else lines.size
    }

    private fun lines(
        text: String,
        fromFile: Boolean
    ): List<String> {
        val raw = text.split('\n').let { if (it.last().isEmpty()) it.dropLast(1) else it }.map { it.removeSuffix("\r") }
        val cut = if (fromFile && format.cleanup.scissors) raw.takeWhile { !SCISSORS.matches(it) } else raw
        val kept = if (fromFile || format.cleanup.commentLinesAlways) cut.filterNot { it.startsWith("#") } else cut
        val trimmed = if (format.cleanup.trimTrailingWhitespace) kept.map { it.trimEnd(*SPACE) } else kept
        val collapsed =
            if (format.collapseBlankLines) {
                trimmed.filterIndexed { index, line ->
                    line.isNotEmpty() ||
                        trimmed.getOrNull(index - 1)?.isNotEmpty() == true
                }
            } else {
                trimmed
            }
        return collapsed.dropLastWhile { line -> line.all { it == ' ' } }
    }

    private fun String.characters(): Int = if (format.utf16) length else codePointCount(0, length)

    private companion object {
        const val BODY_START = 2
        const val MIN_LINES = 3
        const val NO_BODY = "a blank line and at least one bullet must follow the subject"
        const val NO_BULLET_BEFORE_TRAILERS = "a bullet must follow the subject, before the trailers"
        const val NO_BULLET = "the body has no bullet"
        const val NO_BULLET_AFTER_SUMMARY = "a blank line and at least one bullet must follow the summary"
        const val NO_BLANK_AFTER_SUMMARY = "a blank line must separate the summary from the bullets"
        const val MARKERS = "-*+"
        private val BULLET = Regex("^- [^ ]")
        private val CONTINUATION = Regex("^ {2}[^ ]")
        private val SCISSORS = Regex("^# -+ >8 -+$")

        private val SPACE = charArrayOf(' ', '\t', '\n', '\u000B', '\u000C', '\r')
    }
}

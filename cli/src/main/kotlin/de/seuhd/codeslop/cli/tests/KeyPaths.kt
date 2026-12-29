package de.seuhd.codeslop.cli.tests

/**
 * Finds the numbers in a build file, each with the path of the keys and elements around it, such as
 * `coverageThreshold.global.lines` in a Jest configuration or `rule.limit.minimum` in a POM. The path follows XML
 * elements, the braces of JSON, JavaScript, or a build script, and YAML indentation. It finds a number only on the line
 * of its key. A name in angle brackets is an element only when the text closes it, unlike a type argument in Kotlin. A
 * key starts only after a character that cannot be part of it, so a long word takes linear time.
 */
object KeyPaths {
    private const val KEY = """(?<![\w.$-])[\w.$-]++"""
    private const val NUMBER = """\d+(?:\.\d+)?"""
    private val CLOSING = Regex("""</\s*([\w.:-]+)""")
    private val TOKEN =
        Regex(
            """</\s*(?<close>[\w.:-]+)\s*>|<(?<open>[\w.:-]+)(?:\s[^<>]*)?(?<empty>/?)>|""" +
                """(?<q1>["']?)(?<block>$KEY)\k<q1>\s*[:=]\s*\{|""" +
                """(?<q2>["']?)(?<key>$KEY)\k<q2>\s*[:=]\s*["']?(?<value>$NUMBER)|""" +
                """(?<q3>["']?)(?<indented>$KEY)\k<q3>\s*:\s*$|(?<named>$KEY)\s*\{|(?<brace>\{)|(?<end>})|""" +
                """(?<number>$NUMBER)"""
        )

    private class Level(
        val key: String,
        val indent: Int,
        val element: Boolean = false
    )

    /** Each number in [text] with the path of its keys, in text order. */
    fun numbers(text: String): List<Pair<String, Double>> {
        val found = mutableListOf<Pair<String, Double>>()
        val levels = ArrayDeque<Level>()
        val closed = CLOSING.findAll(text).map { it.groupValues[1] }.toSet()
        for (line in text.lines()) {
            val indent = line.takeWhile { it == ' ' }.length
            if (line.isNotBlank()) {
                while (levels.lastOrNull()?.let { it.indent >= indent } == true) levels.removeLast()
            }
            TOKEN
                .findAll(line)
                .filter { token -> token.groups["open"]?.let { it.value in closed } != false }
                .forEach { step(it, indent, levels, found) }
        }
        return found
    }

    private fun step(
        match: MatchResult,
        indent: Int,
        levels: ArrayDeque<Level>,
        found: MutableList<Pair<String, Double>>
    ) {
        val group = { name: String -> match.groups[name]?.value }
        val level = level(group, indent)
        val closed = group("close")
        when {
            level != null -> levels += level
            closed != null -> close(levels, closed)
            group("end") != null -> if (levels.lastOrNull()?.indent == -1) levels.removeLast()
            else -> number(group, levels)?.let { found += it }
        }
    }

    private fun level(
        group: (String) -> String?,
        indent: Int
    ): Level? {
        val element = group("open")?.takeIf { group("empty").isNullOrEmpty() }
        val block = group("block") ?: group("named") ?: group("brace")?.let { "" }
        val indented = group("indented")
        return when {
            element != null -> Level(element, -1, element = true)
            block != null -> Level(block, -1)
            indented != null -> Level(indented, indent)
            else -> null
        }
    }

    private fun number(
        group: (String) -> String?,
        levels: List<Level>
    ): Pair<String, Double>? {
        val value = group("value")
        val bare = group("number")?.takeIf { levels.lastOrNull()?.element == true }
        return when {
            value != null -> path(levels, group("key")) to value.toDouble()
            bare != null -> path(levels, null) to bare.toDouble()
            else -> null
        }
    }

    private fun close(
        levels: ArrayDeque<Level>,
        name: String
    ) {
        val open = levels.indexOfLast { it.element && it.key == name }
        while (open >= 0 && levels.size > open) levels.removeLast()
    }

    private fun path(
        levels: List<Level>,
        key: String?
    ): String = (levels.map { it.key } + listOfNotNull(key)).filter { it.isNotEmpty() }.joinToString(".")
}

package de.seuhd.codeslop.cli.catalog

/**
 * The names of languages, frameworks, and tools that a general rule must not use. A name matches in any case, with or
 * without hyphens, dots, or spaces between its parts, and with a plural or version suffix, so that `JUnit` matches
 * `junit-style`, `JUnit5`, and `JUnit's`. A name that is also an English word, such as `Go`, matches only in the
 * spelling that the vocabulary gives, and the vocabulary leaves it out when that spelling is lowercase.
 */
class Vocabulary(
    names: Collection<String>
) {
    private val entries: List<Entry> =
        names
            .mapNotNull(::entry)
            .distinctBy { it.key to it.spelling }

    private val longest = entries.maxOfOrNull { it.parts } ?: 1

    /** The names that [text] uses, in the spelling of the vocabulary. */
    fun find(text: String): List<String> {
        val words = words(text)
        val found = linkedSetOf<String>()
        for (start in words.indices) {
            var joined = ""
            for (end in start until minOf(words.size, start + longest + SPLIT_PARTS)) {
                joined += words[end].lowercase()
                val single = end == start
                entries.filter { it.matches(joined, words[start], single) }.forEach { found += it.name }
            }
        }
        return found.toList()
    }

    private data class Entry(
        val name: String,
        val key: String,
        val parts: Int,
        /** The only spelling that matches, for a name that is also an English word. */
        val spelling: String?
    ) {
        fun matches(
            joined: String,
            first: String,
            single: Boolean
        ): Boolean {
            val suffix = joined.removePrefix(key)
            return when {
                spelling != null -> single && first == spelling
                !joined.startsWith(key) -> false
                else -> suffix in PLURALS || suffix.all(Char::isDigit) || (single && key.length >= MIN_PREFIX)
            }
        }
    }

    private companion object {
        /** The words of the English language that are also the names of languages or tools, such as `go`. */
        val COMMON = setOf("go", "node", "shell", "swift", "testing", "test", "tests", "comments", "rust", "deno")

        val PLURALS = setOf("s", "es")

        /** The length from which a name also matches the words that start with it, such as `kotlinx` for `kotlin`. */
        const val MIN_PREFIX = 4

        /** How many more parts than the longest name a joined run of words may have, as in `assert-j`. */
        const val SPLIT_PARTS = 1

        fun words(text: String): List<String> =
            Regex("[A-Za-z0-9]+")
                .findAll(text.replace(Regex("(?<=[A-Za-z])#"), "sharp").replace(Regex("(?<=[A-Za-z])\\+\\+"), "pp"))
                .map { it.value }
                .toList()

        fun entry(name: String): Entry? {
            val words = words(name)
            val key = words.joinToString("") { it.lowercase() }
            val common = key in COMMON
            val skipped = key.isEmpty() || (common && name == name.lowercase())
            return if (skipped) null else Entry(name, key, words.size, name.takeIf { common })
        }
    }
}

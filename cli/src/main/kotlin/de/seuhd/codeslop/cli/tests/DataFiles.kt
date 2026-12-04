package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.json.Json
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.util.Glob

/**
 * The data files of the production code among the [files] of a repository, whose values are production text, as the
 * string literals of the production code are. A data file is a file of tab-separated values, comma-separated values, or
 * JSON outside the directories of the tests and of the tools. A string literal of a production file names it by its
 * path, or a glob of `[tests] data` does. [read] gives the text of a file.
 */
class DataFiles(
    private val files: List<String>,
    private val testFiles: TestFiles,
    config: Config,
    private val read: (String) -> String?
) {
    private val globs = config.strings(KEY).orEmpty()
    private val candidates: Map<String, List<String>> by lazy {
        files
            .filter { readable(it) && !TestFiles.inSupportDirectory(it) && !testFiles.isGenerated(it) }
            .groupBy { it.substringAfterLast('/') }
    }
    private val configured: List<String> by lazy {
        val patterns = globs.map(::Glob)
        files.filter { path -> readable(path) && patterns.any { it.matches(path) } }
    }
    private val phrases = mutableMapOf<String, List<Phrase>>()

    /** The data files that a string literal of one of the [production] files names, and the files of `[tests] data`. */
    fun of(production: List<SourceFile>): Set<String> = (production.flatMap(::named) + configured).toSortedSet()

    /** The globs of `[tests] data` that name no file of tab-separated values, comma-separated values, or JSON. */
    fun unmatched(): List<String> =
        globs.filter { glob ->
            val pattern = Glob(glob)
            files.none { readable(it) && pattern.matches(it) }
        }

    /** The phrases of the values of the data file [path], none when the file cannot be read. */
    fun phrases(path: String): List<Phrase> =
        phrases.getOrPut(path) { read(path)?.let { values(path, it) }.orEmpty().flatMap(Phrases::ofValue) }

    /**
     * The data files that a string literal of [file] names by a path relative to the directory of [file] or to the
     * root. A literal also names a data file by the end of its path, such as `$REPO_DIR/mac/products.tsv`.
     */
    fun named(file: SourceFile): Set<String> {
        val directory = file.path.substringBeforeLast('/', "")
        return (file.strings - file.documentation).flatMapTo(sortedSetOf()) { span ->
            PATH.findAll(file.text.substring(span.range)).flatMap { token ->
                candidates[token.value.substringAfterLast('/')].orEmpty().filter { names(token.value, directory, it) }
            }
        }
    }

    private fun names(
        token: String,
        directory: String,
        path: String
    ): Boolean {
        val named = token.split('/').filter { it.isNotEmpty() && it != "." }
        val parts = path.split('/')
        val common = minOf(named.size, parts.size)
        val ends = named.takeLast(common) == parts.takeLast(common) && (common == parts.size || common > 1)
        return ends || resolve(directory, named) == path
    }

    private fun resolve(
        directory: String,
        named: List<String>
    ): String? {
        val parts = directory.split('/').filter { it.isNotEmpty() }.toMutableList()
        for (part in named) {
            if (part != "..") {
                parts += part
            } else if (parts.isEmpty()) {
                return null
            } else {
                parts.removeAt(parts.lastIndex)
            }
        }
        return parts.joinToString("/")
    }

    companion object {
        /** The key of the globs of the data files that no production file names by its path. */
        const val KEY = "tests.data"

        private val EXTENSIONS = setOf("tsv", "csv", "json")
        private val PATH = Regex("""[\p{L}\p{N}_.@+~/-]+""")

        /** Whether [values] reads the file [path]: a file of tab-separated values, comma-separated values, or JSON. */
        fun readable(path: String): Boolean = extension(path) in EXTENSIONS

        private fun extension(path: String): String =
            path.substringAfterLast('/').substringAfterLast('.', "").lowercase()

        /**
         * The values of the data file [path] with the text [text]: the fields of each line of a table, or the strings
         * of a JSON document without the names of its members. A JSON document that does not parse has none.
         */
        fun values(
            path: String,
            text: String
        ): List<String> =
            when (extension(path)) {
                "tsv" -> text.lines().flatMap { it.split('\t') }
                "csv" -> csv(text)
                else -> runCatching { strings(Json.parse(text)) }.getOrDefault(emptyList())
            }.filter { it.isNotBlank() }

        private fun strings(value: Any?): List<String> =
            when (value) {
                is String -> listOf(value)
                is List<*> -> value.flatMap(::strings)
                is Map<*, *> -> value.values.flatMap(::strings)
                else -> emptyList()
            }

        // External: https://www.rfc-editor.org/rfc/rfc4180#section-2 a quoted field holds commas, breaks, and ""
        private fun csv(text: String): List<String> {
            val fields = mutableListOf<String>()
            val field = StringBuilder()
            var quoted = false
            var index = 0
            while (index < text.length) {
                val c = text[index]
                val escaped = quoted && c == '"' && text.getOrNull(index + 1) == '"'
                when {
                    escaped -> field.append(c)
                    c == '"' -> quoted = !quoted
                    !quoted && (c == ',' || c == '\n' || c == '\r') -> fields += field.toString().also { field.clear() }
                    else -> field.append(c)
                }
                index += if (escaped) 2 else 1
            }
            return fields + field.toString()
        }
    }
}

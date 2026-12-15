package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.json.Json
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.util.Glob

/**
 * The data files among the [files] of a repository: TSV, CSV, and JSON files that a string literal in a production file
 * names or that a glob of `[tests] data` matches. A literal names only a file outside test and tool directories such as
 * `.github`, while a glob can also match a file in a test directory. Their values count as production text, as the
 * string literals of the production code do. [read] returns the text of a file.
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

    /** The data files that a string literal in one of the [production] files names, and those of `[tests] data`. */
    fun of(production: List<SourceFile>): Set<String> = (production.flatMap(::named) + configured).toSortedSet()

    /** The globs of `[tests] data` that do not match a TSV, CSV, or JSON file. */
    fun unmatched(): List<String> =
        globs.filter { glob ->
            val pattern = Glob(glob)
            files.none { readable(it) && pattern.matches(it) }
        }

    /** The phrases in the values of the data file [path], or none when the file cannot be read. */
    fun phrases(path: String): List<Phrase> =
        phrases.getOrPut(path) { read(path)?.let { values(path, it) }.orEmpty().flatMap(Phrases::ofValue) }

    /**
     * The data files that a string literal in [file] names by a path relative to the directory of [file] or to the
     * root. A literal such as `$REPO_DIR/mac/products.tsv` also names `mac/products.tsv`, since one path ends with the
     * other.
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
        /** The configuration key for globs of data files that no production file names by path. */
        const val KEY = "tests.data"

        private val EXTENSIONS = setOf("tsv", "csv", "json")
        private val PATH = Regex("""[\p{L}\p{N}_.@+~/-]+""")

        /** Whether [values] can read [path], that is, whether it is a TSV, CSV, or JSON file. */
        fun readable(path: String): Boolean = extension(path) in EXTENSIONS

        private fun extension(path: String): String =
            path.substringAfterLast('/').substringAfterLast('.', "").lowercase()

        /**
         * The values in [text], the content of the data file [path]: the fields of each table row, or the strings of a
         * JSON document without its member names. A JSON document that does not parse has no values.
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

        // External: https://www.rfc-editor.org/rfc/rfc4180#section-2 a quoted field holds commas, line breaks, and ""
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

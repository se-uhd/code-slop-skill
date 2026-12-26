package de.seuhd.codeslop.cli.tests.detectors.kotlin

import de.seuhd.codeslop.cli.lang.DeclaredFunction
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Tokens
import de.seuhd.codeslop.cli.lang.qualified
import de.seuhd.codeslop.cli.lang.word
import de.seuhd.codeslop.cli.tests.ScanContext
import de.seuhd.codeslop.cli.tests.TestFiles

internal class KotlinIndex private constructor(
    private val context: ScanContext
) {
    private val adapter = Languages.all.first { it.id == KOTLIN }
    private val files = mutableMapOf<String, SourceFile?>()
    private val classes = mutableMapOf<String, List<KotlinClass>>()
    private val functions = mutableMapOf<String, List<DeclaredFunction>>()
    private val http = mutableMapOf<String, Boolean>()
    private val packages = mutableMapOf<String, String>()
    private val productions = mutableMapOf<String, Boolean>()

    private val paths: List<String> by lazy {
        context.repositoryFiles.filter { path ->
            SOURCES.any { path.endsWith(it) } && !context.testFiles.isGenerated(adapter, path)
        }
    }

    private val declarations: Map<String, String> by lazy {
        buildMap {
            for (path in paths) {
                val text = context.read(path) ?: continue
                val prefix =
                    PACKAGE
                        .find(text)
                        ?.groupValues
                        ?.get(1)
                        ?.let { "$it." }
                        .orEmpty()
                val patterns = if (path.endsWith(JAVA)) listOf(JAVA_TYPE) else DECLARATIONS
                text
                    .lineSequence()
                    .filter { line -> HINTS.any { it in line } }
                    .flatMap { line -> patterns.mapNotNull { it.find(line) } }
                    .forEach { putIfAbsent(prefix + it.groupValues[1], path) }
            }
        }
    }

    /** The simple names of the types and the functions that the production code declares. */
    val productionNames: Set<String> by lazy {
        declarations
            .filterValues { production(it) }
            .keys
            .map { it.substringAfterLast('.') }
            .toSet()
    }

    private val productionDirectories: Set<String> by lazy {
        paths
            .filter { production(it) }
            .flatMap { path -> path.split('/').dropLast(1).runningReduce { a, b -> "$a/$b" } }
            .toSet()
    }

    /** The source file at [path], or null when it cannot be read. */
    fun file(path: String): SourceFile? =
        files.getOrPut(path) { context.read(path)?.let { SourceFile(path, adapter, it) } }

    /** The named functions with a body in [file], including those with a name in backticks. */
    fun functions(file: SourceFile): List<DeclaredFunction> =
        functions.getOrPut(file.path) { KotlinClass.functions(file) }

    /** The classes that [file] declares, in source order. */
    fun classes(file: SourceFile): List<KotlinClass> = classes.getOrPut(file.path) { KotlinClass.of(file) }

    /** The path of the file that declares [qualified] or its longest declared prefix, such as a class, or null. */
    fun declaring(qualified: String): String? =
        generateSequence(qualified) { name -> name.substringBeforeLast('.', "").ifEmpty { null } }
            .firstNotNullOfOrNull { declarations[it] }

    /** The path of the file that declares [name] as [file] uses it, through an import or in the package of [file]. */
    fun declaring(
        file: SourceFile,
        name: String
    ): String? = declaring(qualify(file, name))

    /** The other Kotlin files in the directory of [path] and in its parent directories inside its source set. */
    fun around(path: String): List<String> {
        val directory = path.substringBeforeLast('/', "")
        val root = SOURCE_ROOT.find(directory)?.let { directory.substring(0, it.range.last + 1) } ?: directory
        return paths.filter { other ->
            val parent = other.substringBeforeLast('/', "")
            other != path && other.endsWith(KOTLIN_FILE) && parent.startsWith(root) &&
                (directory == parent || directory.startsWith("$parent/"))
        }
    }

    /** Whether [path] is a production file, including a Java file outside the test and support directories. */
    fun production(path: String): Boolean =
        productions.getOrPut(path) {
            context.testFiles.isProduction(path) ||
                (path.endsWith(JAVA) && !JAVA_TEST.containsMatchIn(path) && !TestFiles.inSupportDirectory(path))
        }

    /**
     * Whether the test directory [directory] mirrors a production directory, such as `data/src/test/kotlin/x/system`
     * for `data/src/main/kotlin/x/system`. Its name is then a package name, not a test level.
     */
    fun mirrorsProduction(directory: String): Boolean =
        SOURCE_SET.find(directory)?.let { set ->
            directory.replaceRange(set.range, set.groupValues[1] + "src/main/") in productionDirectories
        } == true

    /**
     * Whether the file at [path] sends requests because it imports an HTTP client, directly or through a test or
     * production file of the repository that imports one.
     */
    fun sendsRequests(path: String): Boolean =
        http[path] ?: run {
            http[path] = false
            val file = file(path)
            val result =
                file != null && (clientImport(file) || imported(file).any { it != path && sendsRequests(it) })
            http[path] = result
            result
        }

    private fun imported(file: SourceFile): List<String> = importedNames(file).mapNotNull { declaring(it) }.distinct()

    /** The qualified name of [name] in [file], through the import of its first segment or else in the package. */
    fun qualify(
        file: SourceFile,
        name: String
    ): String {
        val first = name.substringBefore('.')
        return when {
            file.imports.binds(first) -> {
                file.imports.resolve(name)
            }

            first.firstOrNull()?.isLowerCase() == true && '.' in name -> {
                name
            }

            else -> {
                packages.getOrPut(file.path) { packageOf(file).orEmpty() }.ifEmpty { null }?.let { "$it.$name" }
                    ?: name
            }
        }
    }

    companion object {
        const val KOTLIN = "kotlin"
        private val PACKAGE = Regex("""(?m)^\s*package\s+([\w.]+)""")
        private val TYPE =
            Regex(
                """(?m)^[ \t]*(?:(?:public|internal|private|protected|abstract|open|sealed|data|enum|annotation|""" +
                    """inner|value|final|fun)\s+)*(?:class|interface|object)\s+(\w+)"""
            )
        private val FUNCTION =
            Regex("""(?m)^(?:(?:public|internal|private)\s+)?fun\s+(?:<[^>\n]*>\s*)?(?:[\w.?<>]+\.)?(\w+)""")
        private val DECLARATIONS = listOf(TYPE, FUNCTION)
        private val HINTS = listOf("class", "interface", "object", "fun", "enum", "record")
        private val JAVA_TYPE =
            Regex(
                """(?m)^[ \t]*(?:(?:public|protected|private|abstract|final|static|sealed)\s+)*""" +
                    """(?:class|interface|enum|record)\s+(\w+)"""
            )
        private val JAVA_TEST = Regex("""(^|/)src/[^/]*[tT]est[^/]*/|(?:Test|Tests|IT)\.java$""")
        private val SOURCE_ROOT = Regex("(^|/)src/[^/]+/(?:kotlin|java)")
        private const val JAVA = ".java"
        private const val KOTLIN_FILE = ".kt"
        private val SOURCES = listOf(KOTLIN_FILE, JAVA)
        private val SOURCE_SET = Regex("(^|/)src/[^/]*[tT]est[^/]*/")

        private val CLIENT_PACKAGES =
            listOf(
                "org.springframework.test.web.",
                "org.springframework.web.client.",
                "org.springframework.web.reactive.function.client.",
                "org.springframework.boot.test.web.client.",
                "java.net.http.",
                "io.restassured.",
                "okhttp3.",
                "io.ktor.client.",
                "org.apache.hc.client5.",
                "org.apache.http.client."
            )

        private fun clientImport(file: SourceFile): Boolean =
            importedNames(file).any { name -> CLIENT_PACKAGES.any { name.startsWith(it) } }

        private fun importedNames(file: SourceFile): List<String> {
            val tokens = file.tokens
            return tokens.indices
                .filter { tokens.isWord(it, "import") }
                .map { tokens.qualified(it + 1).joinToString(".") { index -> tokens[index].text } }
        }

        /** The index of the Kotlin and Java files of the repository, built once per scan of [context]. */
        fun of(context: ScanContext): KotlinIndex = context.shared("kotlin-index") { KotlinIndex(context) }

        /** The package that [file] declares, or null. */
        fun packageOf(file: SourceFile): String? {
            val tokens = file.tokens
            val keyword = tokens.indices.firstOrNull { tokens.isWord(it, "package") } ?: return null
            return tokens.qualified(keyword + 1).joinToString(".") { tokens[it].text }.ifEmpty { null }
        }

        /** The simple names of the annotations before the declaration keyword at [keyword], resolved by the imports. */
        fun annotationsBefore(
            file: SourceFile,
            keyword: Int
        ): Set<String> {
            val tokens = file.tokens
            return generateSequence(previous(tokens, keyword)) { previous(tokens, it.first) }
                .mapNotNull { it.second }
                .map { file.imports.resolve(it).substringAfterLast('.') }
                .toSet()
        }

        /** The index of the first annotation or modifier token before the keyword at [keyword], or [keyword] itself. */
        fun declarationStart(
            tokens: Tokens,
            keyword: Int
        ): Int =
            generateSequence(previous(tokens, keyword)) { previous(tokens, it.first) }.lastOrNull()?.first ?: keyword

        private fun previous(
            tokens: Tokens,
            index: Int
        ): Pair<Int, String?>? {
            val last = index - 1
            val name = if (tokens.isSymbol(last, ")")) tokens.partner(last) - 1 else last
            var first = name
            while (tokens.word(first) != null && tokens.isSymbol(first - 1, ".") && tokens.word(first - 2) != null) {
                first -= 2
            }
            val target = tokens.isSymbol(first - 1, ":") && tokens.word(first - 2) != null
            val at = if (target) first - 3 else first - 1
            return when {
                tokens.word(last) in MODIFIERS -> {
                    last to null
                }

                tokens.word(first) != null && tokens.isSymbol(at, "@") -> {
                    at to (first..name step 2).joinToString(".") { tokens[it].text }
                }

                else -> {
                    null
                }
            }
        }

        private val MODIFIERS =
            setOf(
                "public",
                "internal",
                "private",
                "protected",
                "open",
                "override",
                "abstract",
                "final",
                "lateinit",
                "const",
                "suspend",
                "inline",
                "operator",
                "infix",
                "data",
                "inner",
                "enum",
                "sealed",
                "annotation",
                "value"
            )
    }
}

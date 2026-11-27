package de.seuhd.codeslop.cli.tests.detectors.kotlin

import de.seuhd.codeslop.cli.lang.Chain
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Token
import de.seuhd.codeslop.cli.lang.Tokens
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.Finding
import de.seuhd.codeslop.cli.tests.PatternDetector
import de.seuhd.codeslop.cli.tests.ScanContext
import de.seuhd.codeslop.cli.tests.Severity

private const val PROFILE = "kotlin/jvm"

/** I5: a fixed sleep, and a delay of coroutines that runs in real time in `runBlocking`. */
class JvmSleep : Detector {
    override val rule = "I5"
    override val profile = PROFILE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> {
        val tokens = file.tokens
        val blocking =
            file.calls
                .filter { it.simpleName == "runBlocking" && it.link.lambda != null }
                .map { inside(tokens, it.link.lambda!!) }
        return file.calls
            .filter { call ->
                sleep(call.name.removePrefix("java.lang.")) ||
                    (call.name in DELAYS && blocking.any { call.link.index in it })
            }.filter { !file.loops.polling(tokens[it.link.index].start) }
            .map {
                Finding(
                    it.line,
                    "A fixed sleep makes the test slow and flaky. Wait for the event, or control the clock."
                )
            }.distinct()
    }

    private fun sleep(name: String): Boolean {
        val segments = name.split('.')
        return segments.size >= 2 && segments.last() == "sleep" &&
            (segments[segments.size - 2] == "Thread" || segments[segments.size - 2] in UNITS)
    }

    private companion object {
        private val UNITS = setOf("NANOSECONDS", "MICROSECONDS", "MILLISECONDS", "SECONDS", "MINUTES", "HOURS", "DAYS")
        private val DELAYS = setOf("delay", "kotlinx.coroutines.delay")
    }
}

/** I3: reflection into the internals of the code under test. */
class JvmReflection : Detector {
    override val rule = "I3"
    override val profile = PROFILE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> {
        val tokens = file.tokens
        return tokens.indices
            .filter { index -> named(file, index) || opened(tokens, index) }
            .map {
                Finding(
                    tokens.line(it),
                    "The test reads internals through reflection. Test through the public interface."
                )
            }.distinct()
    }

    /** Whether the token at [index] names an API of reflection, also through an import of `kotlin.reflect.full`. */
    private fun named(
        file: SourceFile,
        index: Int
    ): Boolean {
        val token = file.tokens[index]
        val resolved = if (token.kind == Token.Kind.WORD) file.imports.resolve(token.text) else ""
        val reflectFull = token.isWord("full") && file.tokens.isWord(index - 2, "reflect")
        return resolved.split('.').any { it in NAMES } || resolved.startsWith("kotlin.reflect.full.") || reflectFull
    }

    /** Whether the token at [index] starts `setAccessible(true)` or `isAccessible = true`. */
    private fun opened(
        tokens: Tokens,
        index: Int
    ): Boolean =
        tokens.isWord(index + 2, "true") &&
            (
                (tokens.isWord(index, "setAccessible") && tokens.isSymbol(index + 1, "(")) ||
                    (tokens.isWord(index, "isAccessible") && tokens.isSymbol(index + 1, "="))
            )

    private companion object {
        private val NAMES =
            setOf(
                "ReflectionTestUtils",
                "ReflectionUtils",
                "getDeclaredField",
                "getDeclaredFields",
                "getDeclaredMethod",
                "getDeclaredMethods",
                "privateLookupIn",
                "trySetAccessible"
            )
    }
}

/** I6: a test that reads the production source text. */
class JvmSourceText : Detector {
    override val rule = "I6"
    override val profile = PROFILE

    private val source = Regex("""^(?:\./)?(?:[\w-]+/)*src/main(?:/|$)""")

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> {
        val tokens = file.tokens
        return file.calls
            .filter { reads(it.name) }
            .mapNotNull { call ->
                val strings = call.arguments.takeWhile { it.count() == 1 && tokens[it.first].isString() }
                val path = strings.joinToString("/") { tokens[it.first].text }
                strings
                    .firstOrNull()
                    ?.takeIf {
                        source.containsMatchIn(
                            path
                        )
                    }?.let { Finding(tokens.line(it.first), MESSAGE) }
            }.distinct()
    }

    private fun reads(name: String): Boolean {
        val segments = name.split('.')
        val last = segments.last()
        val owner = segments.getOrNull(segments.size - 2)
        return last in setOf("File", "Path", "resolve", "getResource", "getResourceAsStream") ||
            (last == "of" && owner == "Path") || (last == "get" && owner == "Paths")
    }

    private companion object {
        const val MESSAGE = "The test reads the production source text. Test the behavior."
    }
}

/** F2: the wall clock. */
class JvmClock :
    PatternDetector(
        "F2",
        PROFILE,
        """\b(?:Instant|LocalDate|LocalDateTime|ZonedDateTime|OffsetDateTime|LocalTime)\.now\s*\(\s*\)|""" +
            """\bSystem\.currentTimeMillis\s*\(""",
        "The test reads the wall clock. Pass a fixed clock if an assertion depends on the time.",
        Severity.CANDIDATE
    )

/** N8: runCatching around the code under test can swallow a failure. */
class JvmRunCatching :
    PatternDetector(
        "N8",
        PROFILE,
        """\brunCatching\s*\{""",
        "runCatching can swallow the failure of the code under test.",
        Severity.CANDIDATE
    )

/** T7: a test that writes a file, which may be its own golden file. */
class JvmFileWrite :
    PatternDetector(
        "T7",
        PROFILE,
        """(?i)\b(?:golden|snapshot|expected|fixture)\w*\b.*\b(?:writeText|Files\.write(?:String)?)\s*\(|""" +
            """\b(?:writeText|Files\.write(?:String)?)\s*\(.*\b(?:golden|snapshot|expected|fixture)""",
        "The test writes a file. Check that it never rewrites its own golden file.",
        Severity.CANDIDATE
    )

/**
 * T2b: the test takes its boundary values from the constant that the production check uses. The detector finds a
 * reference to a `const val` of the production code: qualified by its class or object, imported under any alias, in the
 * scope of `with(Owner)`, or bare in the package of a top-level constant.
 */
class JvmConstraintConstant : Detector {
    override val rule = "T2b"
    override val profile = PROFILE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> {
        val prefixes = context.ruleConfig(rule).strings("prefixes") ?: listOf("MAX_", "MIN_")
        val constants = Constants.of(context, prefixes)
        if (constants.isEmpty()) return emptyList()
        val tokens = file.tokens
        val scope = Scope(file, scopes(file), Constants.packageOf(file))
        return tokens.indices
            .filter { tokens[it].kind == Token.Kind.WORD && it !in file.imports.statements && Chain.starts(tokens, it) }
            .mapNotNull { start ->
                (start..qualifiedEnd(tokens, start) step 2).firstNotNullOfOrNull { end ->
                    scope.reference(start, end).takeIf { reference -> constants.any { reference.matches(it) } }?.let {
                        Finding(tokens.line(end), message(it.name))
                    }
                }
            }.distinct()
    }

    /** The context of the names that a test file uses: its own declarations, its package, and its `with` scopes. */
    private class Scope(
        private val file: SourceFile,
        private val scopes: List<Pair<String, IntRange>>,
        private val pkg: String
    ) {
        private val tokens = file.tokens
        private val local =
            tokens.indices
                .filter {
                    tokens.isWord(
                        it - 1,
                        "val",
                        "var"
                    )
                }.map { tokens[it].text }
                .toSet()

        /** The reference that the words from [start] to [end] make, such as `Rating.MAX` resolved by the imports. */
        fun reference(
            start: Int,
            end: Int
        ): Reference {
            val written = (start..end step 2).joinToString(".") { tokens[it].text }
            val resolved = file.imports.resolve(written)
            val prefix = resolved.substringBeforeLast('.', "")
            return Reference(
                name = resolved.substringAfterLast('.'),
                prefix = prefix,
                scope = scopes.lastOrNull { end in it.second }?.first,
                pkg = pkg,
                local = resolved in local
            )
        }
    }

    /** A name in a test with what qualifies it: a prefix, a `with` scope, or only the package of the test. */
    private data class Reference(
        val name: String,
        private val prefix: String,
        private val scope: String?,
        private val pkg: String,
        private val local: Boolean
    ) {
        fun matches(constant: Constants.Constant): Boolean {
            val owner = prefix.substringAfterLast('.')
            return constant.name == name &&
                when {
                    prefix.isNotEmpty() -> constant.owner?.let { it == owner } ?: (constant.pkg == prefix)
                    scope != null -> constant.owner == scope
                    else -> constant.owner == null && constant.pkg == pkg && !local
                }
        }
    }

    /** The index of the last word of the qualified name that starts at [start], such as `MAX` in `Rating.MAX`. */
    private fun qualifiedEnd(
        tokens: Tokens,
        start: Int
    ): Int {
        var end = start
        while (tokens.isSymbol(end + 1, ".") && tokens.getOrNull(end + 2)?.kind == Token.Kind.WORD) end += 2
        return end
    }

    /** The lambdas of `with(Owner) { ... }` and `Owner.run { ... }`, each with its owner. */
    private fun scopes(file: SourceFile): List<Pair<String, IntRange>> =
        file.calls.mapNotNull { call ->
            val lambda = call.link.lambda ?: return@mapNotNull null
            val owner =
                when {
                    call.simpleName == "with" && call.position == 0 -> {
                        call.arguments
                            .firstOrNull()
                            ?.takeIf { it.count() == 1 }
                            ?.let { file.tokens[it.first].text }
                    }

                    call.simpleName in setOf("run", "apply") && call.position == 1 -> {
                        call.chain.links[0].name
                    }

                    else -> {
                        null
                    }
                }
            owner?.let { it to inside(file.tokens, lambda) }
        }

    private fun message(name: String) =
        "The test takes the limit $name from the production code, so a wrong value of $name passes. Write the " +
            "expected value as a literal."
}

/** The constraint constants of the production code, each with its package and its innermost class or object. */
internal object Constants {
    data class Constant(
        val pkg: String,
        val owner: String?,
        val name: String
    )

    private val DECLARATIONS = setOf("class", "object", "interface")

    fun of(
        context: ScanContext,
        prefixes: List<String>
    ): Set<Constant> =
        context
            .production("kotlin")
            .flatMap { constants(it) }
            .filter { constant -> prefixes.any { constant.name.startsWith(it) } }
            .toSet()

    fun packageOf(file: SourceFile): String {
        val tokens = file.tokens
        val start = tokens.indices.firstOrNull { tokens.isWord(it, "package") } ?: return ""
        var end = start + 1
        while (tokens.isSymbol(end + 1, ".")) end += 2
        return (start + 1..end step 2).joinToString(".") { tokens[it].text }
    }

    private fun constants(file: SourceFile): List<Constant> {
        val tokens = file.tokens
        val pkg = packageOf(file)
        val owners = ArrayDeque<Pair<String, Int>>()
        val found = mutableListOf<Constant>()
        for (index in tokens.indices) {
            while (owners.isNotEmpty() && owners.last().second < index) owners.removeLast()
            val token = tokens[index]
            if (token.isWord(*DECLARATIONS.toTypedArray()) && !tokens.isSymbol(index - 1, "::")) {
                declaration(tokens, index)?.let { owners.addLast(it) }
            }
            if (token.isWord("const") && tokens.isWord(index + 1, "val") &&
                tokens.getOrNull(index + 2)?.kind == Token.Kind.WORD
            ) {
                val owner = owners.lastOrNull { it.first != COMPANION }?.first
                found += Constant(pkg, owner, tokens[index + 2].text)
            }
        }
        return found
    }

    /** The name of the class or object declared at [index] and the index of the brace that closes its body. */
    private fun declaration(
        tokens: Tokens,
        index: Int
    ): Pair<String, Int>? {
        val companion = tokens.isWord(index - 1, "companion")
        val next = tokens.getOrNull(index + 1)?.takeIf { it.kind == Token.Kind.WORD }?.text
        val name = if (companion) COMPANION else next
        var position = index + 1
        var body: Int? = null
        while (name != null && body == null && position < tokens.size) {
            val token = tokens[position]
            when {
                token.isSymbol("{") -> body = position
                ends(tokens, position) -> position = tokens.size
                tokens.partner(position) > position -> position = tokens.partner(position) + 1
                else -> position++
            }
        }
        return if (name != null && body != null) name to tokens.partner(body) else null
    }

    /** Whether the declaration has no body: it ends at `}` or `=`, or another declaration starts on the next line. */
    private fun ends(
        tokens: Tokens,
        index: Int
    ): Boolean {
        val token = tokens[index]
        val starts =
            token.kind == Token.Kind.WORD && token.text in STARTS && tokens.line(index) != tokens.line(index - 1)
        return token.isSymbol("}") || token.isSymbol("=") || starts
    }

    private const val COMPANION = "Companion"
    private val STARTS =
        setOf("class", "object", "interface", "fun", "val", "var", "enum", "data", "private", "internal")
}

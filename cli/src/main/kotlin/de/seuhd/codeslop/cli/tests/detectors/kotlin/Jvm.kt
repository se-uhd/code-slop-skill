package de.seuhd.codeslop.cli.tests.detectors.kotlin

import de.seuhd.codeslop.cli.lang.Call
import de.seuhd.codeslop.cli.lang.Chain
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Token
import de.seuhd.codeslop.cli.lang.Tokens
import de.seuhd.codeslop.cli.lang.firstAfter
import de.seuhd.codeslop.cli.lang.forward
import de.seuhd.codeslop.cli.lang.inside
import de.seuhd.codeslop.cli.lang.pair
import de.seuhd.codeslop.cli.lang.qualified
import de.seuhd.codeslop.cli.lang.size
import de.seuhd.codeslop.cli.lang.word
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.DetectorIssue
import de.seuhd.codeslop.cli.tests.PatternDetector
import de.seuhd.codeslop.cli.tests.ScanContext
import de.seuhd.codeslop.cli.tests.Severity
import de.seuhd.codeslop.cli.tests.detectors.common.BoundaryValues
import de.seuhd.codeslop.cli.tests.detectors.common.ClockDetector
import de.seuhd.codeslop.cli.tests.detectors.common.Limits

private const val PROFILE = "kotlin/jvm"

private fun Tokens.renders(
    range: IntRange,
    texts: Set<String>
): Boolean = range.last - range.first < texts.maxOf { it.length } && render(range) in texts

/**
 * `fixed-wait`: a fixed sleep, including `LockSupport.parkNanos`, the reference `Thread::sleep`, `await` with a
 * timeout on a new `CountDownLatch` that nothing else can count down, and an Awaitility `pollDelay`. A coroutine
 * `delay` counts where it runs in real time: in `runBlocking`, and in `withContext`, `launch`, or `async` on
 * `Dispatchers.Default` or `Dispatchers.IO`.
 */
class JvmSleep : Detector {
    override val rule = "fixed-wait"
    override val profile = PROFILE
    override val standIn get() = true

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<DetectorIssue> {
        val tokens = file.tokens
        val real =
            file.calls
                .filter { it.simpleName == "runBlocking" || dispatched(file, it) }
                .flatMap { call -> listOfNotNull(call.link.lambda?.let { tokens.inside(it) }) + call.arguments }
        val calls =
            file.calls
                .filter { call ->
                    sleep(call.name.removePrefix("java.lang.")) || latch(call) || pollDelay(file, call) ||
                        (call.name in DELAYS && real.any { call.link.index in it })
                }.map { it.link.index }
        val references =
            tokens.indices.filter {
                tokens.isSymbol(it, "::") && tokens.isWord(it - 1, "Thread") &&
                    tokens.isWord(it + 1, "sleep")
            }
        return (calls + references)
            .sorted()
            .filter { !file.loops.polling(tokens[it].start) }
            .map { DetectorIssue(tokens.line(it), MESSAGE) }
            .distinct()
    }

    private fun sleep(name: String): Boolean {
        val segments = name.split('.')
        val owner = segments.getOrNull(segments.size - 2)
        return (segments.last() == "sleep" && (owner == "Thread" || owner in UNITS)) ||
            (segments.last() in PARKS && owner == "LockSupport")
    }

    private fun latch(call: Call): Boolean {
        val links = call.chain.links
        return call.position == 1 && call.simpleName == "await" && call.arguments.size == 2 &&
            links[0].name == "CountDownLatch" && links[0].calls.isNotEmpty()
    }

    private fun pollDelay(
        file: SourceFile,
        call: Call
    ): Boolean {
        if (call.simpleName != "pollDelay" || call.position == 0) return false
        val tokens = file.tokens
        val delay = call.arguments.firstOrNull()
        val zero = delay != null && delay.size == 1 && tokens[delay.first].text in setOf("0", "0L")
        val awaitility =
            file.imports
                .resolve(
                    call.chain.links
                        .first()
                        .name
                ).startsWith("org.awaitility.")
        return awaitility && delay != null && !zero && tokens.render(delay) !in setOf("Duration . ZERO", "ZERO")
    }

    private fun dispatched(
        file: SourceFile,
        call: Call
    ): Boolean {
        val dispatcher = call.arguments.firstOrNull() ?: return false
        return call.simpleName in setOf("withContext", "launch", "async") &&
            file.tokens.renders(dispatcher, DISPATCHERS)
    }

    private companion object {
        private val UNITS = setOf("NANOSECONDS", "MICROSECONDS", "MILLISECONDS", "SECONDS", "MINUTES", "HOURS", "DAYS")
        private val PARKS = setOf("parkNanos", "parkUntil")
        private val DELAYS = setOf("delay", "kotlinx.coroutines.delay")
        private val DISPATCHERS = setOf("Dispatchers . Default", "Dispatchers . IO")
        const val MESSAGE = "A fixed sleep makes the test slow and flaky. Wait for the event, or control the clock."
    }
}

/**
 * `testing-implementation-details`: reflection into the internals of the system under test, also through the Commons
 * Lang `FieldUtils`, and a `@Suppress` of `INVISIBLE_MEMBER` or `INVISIBLE_REFERENCE`, which gives access to internal
 * members.
 */
class JvmReflection : Detector {
    override val rule = "testing-implementation-details"
    override val profile = PROFILE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<DetectorIssue> {
        val tokens = file.tokens
        return tokens.indices
            .filter { index -> named(file, index) || opened(tokens, index) }
            .map {
                DetectorIssue(
                    tokens.line(it),
                    "The test reads internals through reflection. Test through the public interface."
                )
            }.distinct()
    }

    private fun named(
        file: SourceFile,
        index: Int
    ): Boolean {
        val tokens = file.tokens
        val token = tokens[index]
        val resolved = if (token.kind == Token.Kind.WORD) file.imports.resolve(token.text) else ""
        val reflectFull = token.isWord("full") && tokens.isWord(index - 2, "reflect")
        val suppressed =
            token.isWord("Suppress") && tokens.isSymbol(index - 1, "@") && tokens.isSymbol(index + 1, "(") &&
                tokens.inside(index + 1).any { tokens[it].kind == Token.Kind.STRING && tokens[it].text in INVISIBLE }
        return resolved.split('.').any { it in NAMES } || resolved.startsWith("kotlin.reflect.full.") || reflectFull ||
            suppressed
    }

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
                "trySetAccessible",
                "FieldUtils"
            )
        private val INVISIBLE = setOf("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")
    }
}

/**
 * `testing-implementation-details`: a test that reads production source files by a path relative to the working
 * directory, also below `..` or after `System.getProperty("user.dir")`. The path can also start with a variable that
 * holds the working directory, such as `projectDir` in `"$projectDir/src/main/..."` with `val projectDir = File(".")`.
 */
class JvmSourceText : Detector {
    override val rule = "testing-implementation-details"
    override val profile = PROFILE

    private val source = Regex("""^(?:\./|\.\./)*(?:[\w.-]+/)*src/main(?:/|$)""")
    private val variable = Regex("""^\$\{?(\w+)}?/""")

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<DetectorIssue> {
        val tokens = file.tokens
        val directories = workingDirectories(file)
        return file.calls
            .filter { reads(it.name) }
            .mapNotNull { call ->
                val arguments = call.arguments.dropWhile { tokens.renders(it, setOf(USER_DIR)) }
                val strings = arguments.takeWhile { it in tokens.literals }
                val path = strings.joinToString("/") { tokens.literals.text(it) }
                val relative =
                    variable.find(path)?.takeIf { it.groupValues[1] in directories }?.let {
                        path.substring(it.range.last + 1)
                    }
                strings
                    .firstOrNull()
                    ?.takeIf { source.containsMatchIn(relative ?: path) }
                    ?.let { DetectorIssue(tokens.line(it.first), MESSAGE) }
            }.distinct()
    }

    private fun workingDirectories(file: SourceFile): Set<String> {
        val tokens = file.tokens
        return tokens.indices
            .filter { tokens.isWord(it - 1, "val", "var") && tokens.isSymbol(it + 1, "=") }
            .filter { name ->
                val value = Chain.at(tokens, name + 2) ?: return@filter false
                tokens.renders((name + 2)..value.end, WORKING_DIRECTORY)
            }.map { tokens[it].text }
            .toSet()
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
        const val USER_DIR = "System . getProperty ( \"user.dir\" )"
        private val WORKING_DIRECTORY =
            setOf(
                "File ( \".\" )",
                "File ( \"\" )",
                "Path . of ( \".\" )",
                "Path . of ( \"\" )",
                "Paths . get ( \".\" )",
                "Paths . get ( \"\" )",
                USER_DIR,
                "File ( $USER_DIR )"
            )
    }
}

/** `flaky-test`: the wall clock. */
class JvmClock :
    ClockDetector(
        PROFILE,
        """\b(?:Instant|LocalDate|LocalDateTime|ZonedDateTime|OffsetDateTime|LocalTime)\.now\s*\(\s*\)|""" +
            """\bSystem\.currentTimeMillis\s*\(""",
        "The test reads the wall clock. Pass a fixed clock if an assertion depends on the time."
    )

/** `neverfail-test`: runCatching around the system under test can swallow a failure. */
class JvmRunCatching :
    PatternDetector(
        "neverfail-test",
        PROFILE,
        """(?U)\brunCatching\s*(?:\w+@\s*)?\{""",
        "runCatching can swallow the failure of the system under test.",
        Severity.WARNING
    )

/**
 * `neverfail-test`: a `runCatching` statement around an assertion with a discarded result, so the error of a failed
 * assertion is lost. [JvmRunCatching] reports the other uses of `runCatching` as warnings.
 */
class JvmRunCatchingAssertion : Detector {
    override val rule = "neverfail-test"
    override val profile = PROFILE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<DetectorIssue> {
        val tokens = file.tokens
        return file.calls
            .filter { it.position == 0 && it.simpleName == "runCatching" && it.chain.links.size == 1 }
            .filter { call ->
                val lambda = call.link.lambda ?: return@filter false
                val asserts =
                    file.calls.any { inner ->
                        inner.link.index in tokens.inside(lambda) && ASSERTION.containsMatchIn(inner.simpleName)
                    }
                asserts && statement(tokens, call.chain.start) && discarded(tokens, call.chain.end + 1)
            }.map {
                DetectorIssue(
                    it.line,
                    "runCatching swallows the error of the failed assertion and lets the test pass. Remove runCatching."
                )
            }
    }

    private fun statement(
        tokens: Tokens,
        start: Int
    ): Boolean {
        val before = tokens.getOrNull(start - 1) ?: return true
        val ends = before.kind != Token.Kind.SYMBOL || before.text in setOf(")", "]", "}")
        return before.isSymbol("{") || before.isSymbol(";") || (tokens.line(start - 1) != tokens.line(start) && ends)
    }

    private fun discarded(
        tokens: Tokens,
        next: Int
    ): Boolean {
        val after = tokens.getOrNull(next) ?: return false
        val open = if (after.isSymbol("}")) tokens.partner(next) else -1
        val parameters = if (tokens.isSymbol(open - 1, ")")) tokens.partner(open - 1) else -1
        val function = parameters > 0 && Kotlin.declaresFunction(tokens, parameters)
        return (tokens.line(next) != tokens.line(next - 1) && !after.isSymbol("}") && !after.isSymbol(".")) ||
            after.isSymbol(";") || function
    }

    private companion object {
        private val ASSERTION = Regex("^(?:assert\\w*|verify|fail|expect\\w*|should\\w*)$")
    }
}

/** `production-logic-in-test`: a test that writes a file, which may be its own golden file. */
class JvmFileWrite :
    PatternDetector(
        "production-logic-in-test",
        PROFILE,
        """(?i)\b(?:golden|snapshot|expected|fixture)\w*\b.*\b(?:writeText|Files\.write(?:String)?)\s*\(|""" +
            """\b(?:writeText|Files\.write(?:String)?)\s*\(.*\b(?:golden|snapshot|expected|fixture)""",
        "The test writes a file. Check that it never rewrites its own golden file.",
        Severity.WARNING
    )

/**
 * `production-logic-in-test`: the test takes a boundary value (`BoundaryValues`) from the constant that the
 * production check uses, that is, a production `const val` with a limit word in its name, such as `MAX`. The reference
 * may be qualified by its class or object, imported under an alias, or inside `with(Owner)`, `Owner.run`,
 * `Owner.apply`, `Owner.let` as `it`, an extension of `Owner`, or a function with `context(Owner)`. A bare name counts
 * in the package of a top-level constant. The option `prefixes` adds name prefixes that mark a limit.
 */
class JvmBoundaryConstant : Detector {
    override val rule = "production-logic-in-test"
    override val profile = PROFILE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<DetectorIssue> {
        val prefixes = context.ruleConfig(rule).strings("prefixes").orEmpty()
        val constants = Constants.of(context, prefixes)
        if (constants.isEmpty()) return emptyList()
        val tokens = file.tokens
        val scope = Scope(file, scopes(file), Constants.packageOf(file))
        val reads =
            tokens.indices
                .filter { tokens[it].kind == Token.Kind.WORD && it !in file.imports.statements }
                .filter { Chain.starts(tokens, it) }
                .mapNotNull { start ->
                    tokens.qualified(start).firstNotNullOfOrNull { end ->
                        scope
                            .reference(start, end)
                            .takeIf { reference -> constants[reference.name].orEmpty().any { reference.matches(it) } }
                            ?.let { Triple(start, end, it.name) }
                    }
                }
        val values = BoundaryValues(file, reads.map { it.first }, CHECKS)
        return reads
            .filter { [start, end] -> values.boundary(start, end) }
            .map { [_, end, name] -> DetectorIssue(tokens.line(end), message(name)) }
            .distinct()
    }

    private data class Receiver(
        val owner: String,
        val range: IntRange,
        val it: Boolean = false
    )

    private class Scope(
        private val file: SourceFile,
        private val scopes: List<Receiver>,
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

        fun reference(
            start: Int,
            end: Int
        ): Reference {
            val owner = tokens.word(start - 2)?.takeIf { tokens.isSymbol(start - 1, "::") }
            val segments = listOfNotNull(owner) + (start..end step 2).map { tokens[it].text }
            val receiver = scopes.lastOrNull { end in it.range && it.it }?.takeIf { segments.first() == "it" }
            val written =
                (
                    listOfNotNull(receiver?.owner) +
                        segments.drop(
                            if (receiver ==
                                null
                            ) {
                                0
                            } else {
                                1
                            }
                        )
                ).joinToString(".")
            val resolved = file.imports.resolve(written)
            val prefix = resolved.substringBeforeLast('.', "")
            return Reference(
                name = resolved.substringAfterLast('.'),
                prefix = prefix,
                scope = scopes.lastOrNull { end in it.range && !it.it }?.owner,
                pkg = pkg,
                local = resolved in local
            )
        }
    }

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

    private fun scopes(file: SourceFile): List<Receiver> {
        val tokens = file.tokens
        val lambdas =
            file.calls.filter { !it.chain.currentObject }.mapNotNull { call ->
                val lambda = call.link.lambda ?: return@mapNotNull null
                val range = tokens.inside(lambda)
                when {
                    call.simpleName == "with" && call.position == 0 -> {
                        call.arguments
                            .firstOrNull()
                            ?.let { owner(tokens, it) }
                            ?.let { Receiver(it, range) }
                    }

                    call.simpleName in setOf("run", "apply") && call.position == 1 -> {
                        Receiver(call.chain.links[0].name, range)
                    }

                    call.simpleName in setOf("let", "also") && call.position == 1 -> {
                        Receiver(call.chain.links[0].name, range, it = true)
                    }

                    else -> {
                        null
                    }
                }
            }
        return lambdas + functions(file)
    }

    private fun owner(
        tokens: Tokens,
        range: IntRange
    ): String? = tokens.qualified(range.first).takeIf { it.lastOrNull() == range.last }?.let { tokens[it.last()].text }

    private fun functions(file: SourceFile): List<Receiver> {
        val tokens = file.tokens
        return tokens.indices.filter { tokens.isWord(it, "fun") }.flatMap { declaration ->
            val name = tokens.qualified(declaration + 1)
            val parameters = name.lastOrNull()?.plus(1)?.takeIf { tokens.isSymbol(it, "(") }
            val body = parameters?.let { body(tokens, tokens.partner(it) + 1) }
            val extension = name.takeIf { it.size >= 2 }?.let { tokens[it[it.size - 2]].text }
            val contexts = contexts(tokens, declaration)
            if (body == null) emptyList() else (listOfNotNull(extension) + contexts).map { Receiver(it, body) }
        }
    }

    private fun contexts(
        tokens: Tokens,
        declaration: Int
    ): List<String> {
        val close =
            (declaration - 1 downTo 0)
                .firstOrNull {
                    tokens.word(
                        it
                    ) == null
                }?.takeIf { tokens.isSymbol(it, ")") }
        val open = close?.let { tokens.partner(it) }?.takeIf { it > 0 && tokens.isWord(it - 1, "context") }
        return if (open == null) emptyList() else tokens.arguments(open).mapNotNull { owner(tokens, it) }
    }

    private fun body(
        tokens: Tokens,
        from: Int
    ): IntRange? {
        val start =
            tokens
                .forward(from)
                .takeWhile {
                    tokens.line(it) == tokens.line(from - 1) || tokens.isSymbol(it, "=") ||
                        tokens.isSymbol(it, "{")
                }.firstOrNull { tokens.isSymbol(it, "=") || tokens.isSymbol(it, "{") }
        return when {
            start == null -> null
            tokens.isSymbol(start, "{") -> tokens.pair(start)
            else -> start..lineEnd(tokens, start)
        }
    }

    private fun lineEnd(
        tokens: Tokens,
        from: Int
    ): Int {
        var end = from
        while (end + 1 < tokens.size && tokens.line(end + 1) == tokens.line(from)) {
            end = if (tokens.partner(end + 1) > end + 1) tokens.partner(end + 1) else end + 1
        }
        return end
    }

    private fun message(name: String) =
        "The test takes the limit $name from the production code, which lets a wrong value of $name pass. " +
            "Write the expected value as a literal."

    private companion object {
        private val CHECKS = BoundaryValues.Checks(expectedFirst = true)
    }
}

internal object Constants {
    data class Constant(
        val pkg: String,
        val owner: String?,
        val name: String
    )

    private val DECLARATIONS = setOf("class", "object", "interface")

    /**
     * The production constants with a limit word in the name, such as `MAX_TITLE` or `TITLE_LIMIT`, or a name that
     * starts with one of [prefixes], grouped by name and read once per scan. A string constant is not a limit.
     */
    fun of(
        context: ScanContext,
        prefixes: List<String>
    ): Map<String, List<Constant>> =
        context.shared("kotlin-constants:${prefixes.joinToString(",")}") {
            context
                .production("kotlin")
                .flatMap { constants(it) }
                .filter { constant -> Limits.limit(constant.name, prefixes) }
                .distinct()
                .groupBy { it.name }
        }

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
            val name = tokens.word(index + 2)
            val value = tokens.firstAfter(index + 2) { tokens.isSymbol(it, "=") }?.let { tokens.getOrNull(it + 1) }
            val constant = token.isWord("const") && tokens.isWord(index + 1, "val")
            if (constant && name != null && value?.kind != Token.Kind.STRING) {
                found += Constant(pkg, owners.lastOrNull { it.first != COMPANION }?.first, name)
            }
        }
        return found
    }

    private fun declaration(
        tokens: Tokens,
        index: Int
    ): Pair<String, Int>? {
        val name = (if (tokens.isWord(index - 1, "companion")) COMPANION else tokens.word(index + 1)) ?: return null
        val body = tokens.forward(index + 1).takeWhile { !ends(tokens, it) }.firstOrNull { tokens.isSymbol(it, "{") }
        return body?.let { name to tokens.partner(it) }
    }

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
        setOf(
            "class",
            "object",
            "interface",
            "fun",
            "val",
            "var",
            "enum",
            "data",
            "private",
            "internal",
            "public",
            "protected",
            "companion",
            "const",
            "open",
            "abstract",
            "sealed",
            "inner",
            "value",
            "annotation",
            "override",
            "lateinit",
            "typealias",
            "init"
        )
}

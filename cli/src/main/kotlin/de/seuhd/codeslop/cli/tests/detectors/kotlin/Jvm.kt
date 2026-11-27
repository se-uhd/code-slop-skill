package de.seuhd.codeslop.cli.tests.detectors.kotlin

import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.Hit
import de.seuhd.codeslop.cli.tests.PatternDetector
import de.seuhd.codeslop.cli.tests.ScanContext
import de.seuhd.codeslop.cli.tests.Severity

private const val PROFILE = "kotlin/jvm"

/** I5: a fixed sleep. */
class JvmSleep :
    PatternDetector(
        "I5",
        PROFILE,
        """\b(?:Thread\.sleep|(?:TimeUnit\.)?(?:NANOSECONDS|MICROSECONDS|MILLISECONDS|SECONDS|MINUTES)\.sleep)\s*\(""",
        "A fixed sleep makes the test slow and flaky. Wait for the event, or control the clock.",
        inPollingLoops = false
    )

/** I3: reflection into the internals of the code under test. */
class JvmReflection :
    PatternDetector(
        "I3",
        PROFILE,
        """\b(?:ReflectionTestUtils|getDeclaredFields?|getDeclaredMethods?|kotlin\.reflect\.full)\b|""" +
            """\bsetAccessible\s*\(\s*true|\bisAccessible\s*=\s*true""",
        "The test reads internals through reflection. Test through the public interface.",
        inImports = true
    )

/** I6: a test that reads the production source text. */
class JvmSourceText : Detector {
    override val rule = "I6"
    override val profile = PROFILE

    private val source = Regex("""^(?:\./)?(?:[\w-]+/)*src/main/""")
    private val read = Regex("""(?:Path\.of|Paths\.get|File|resolve|getResource)\s*\(\s*"$""")

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Hit> =
        file.strings
            .filter { source.containsMatchIn(file.text.substring(it.range)) }
            .filter { read.containsMatchIn(file.code.substring(maxOf(0, it.start - LOOK_BACK), it.start)) }
            .map { Hit(file.lineOf(it.start), "The test reads the production source text. Test the behavior.") }
            .distinct()

    private companion object {
        const val LOOK_BACK = 40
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
 * reference `Owner.NAME` to a `const val` of a production class or object, and a bare `NAME` that the test imports.
 */
class JvmConstraintConstant : Detector {
    override val rule = "T2b"
    override val profile = PROFILE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Hit> {
        val prefixes = context.ruleConfig(rule).strings("prefixes") ?: listOf("MAX_", "MIN_")
        val constants = Constants.of(context, prefixes)
        if (constants.isEmpty()) return emptyList()
        val imported =
            Regex("""^import\s+[\w.]+\.(\w+)\s*$""", RegexOption.MULTILINE)
                .findAll(file.code)
                .map { it.groupValues[1] }
                .filter { name -> constants.any { it.second == name } }
                .toSet()
        val reference = Regex("""\b(?:(\w+)\s*\.\s*)?([A-Z][A-Z0-9_]*)\b""")
        return file.codeLines.withIndex().flatMap { (index, line) ->
            if (line.trimStart().startsWith("import ")) return@flatMap emptyList()
            reference
                .findAll(line)
                .filter { match ->
                    val owner = match.groups[1]?.value
                    val name = match.groupValues[2]
                    if (owner == null) name in imported else (owner to name) in constants
                }.map { it.groupValues[2] }
                .distinct()
                .map { Hit(index + 1, message(it)) }
                .toList()
        }
    }

    private fun message(name: String) =
        "The test takes the limit $name from the production code, so a wrong value of $name passes. Write the " +
            "expected value as a literal."
}

/** The constraint constants of the production code, as pairs of the owning class or object and the name. */
internal object Constants {
    private val owner = Regex("""\b(?:class|object|interface)\s+(\w+)""")
    private val constant = Regex("""\bconst\s+val\s+(\w+)""")

    fun of(
        context: ScanContext,
        prefixes: List<String>
    ): Set<Pair<String, String>> =
        context
            .production("kotlin")
            .flatMap { file ->
                constant
                    .findAll(file.code)
                    .map { match ->
                        val owners = owner.findAll(file.code.substring(0, match.range.first)).map { it.groupValues[1] }
                        val name =
                            owners.lastOrNull { it != "object" }
                                ?: file.path.substringAfterLast('/').removeSuffix(".kt")
                        name to match.groupValues[1]
                    }.toList()
            }.filter { (_, name) -> prefixes.any { name.startsWith(it) } }
            .toSet()
}

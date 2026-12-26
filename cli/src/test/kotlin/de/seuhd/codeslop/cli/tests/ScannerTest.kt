package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.lang.CommentLanguages
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.kotlin.KotlinLanguage
import de.seuhd.codeslop.cli.support.HANG_SECONDS
import de.seuhd.codeslop.cli.support.OutputRows
import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.support.valuesIn
import de.seuhd.codeslop.cli.support.withCpuTime
import de.seuhd.codeslop.cli.support.words
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.entry
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.TimeUnit

class ScannerTest {
    @TempDir
    lateinit var work: Path

    private val repository by lazy { Repository(work) }
    private val path = "src/test/kotlin/ATest.kt"

    private fun scan(
        text: String,
        config: Config = Config.EMPTY
    ): ScanResult {
        repository.write(path, text)
        return Scanner(repository.root, config).scan(listOf(path))
    }

    private fun ScanResult.lines() = errors.map { it.rule to it.line }

    @Test
    fun `a full scan that does not find a test file reports this and names the languages that it reads`() {
        repository.write("application/src/test/java/demo/AppTest.java", "class AppTest {}\n")
        repository.write("README.md", "x\n")
        repository.commit()

        val notes = Scanner(repository.root, Config.EMPTY).scan(null).notes
        repository.write("src/test/kotlin/ATest.kt", "class ATest\n")
        repository.commit()
        val found = Scanner(repository.root, Config.EMPTY).scan(null).notes

        assertThat(OutputRows.kinds(notes.joinToString("\n"))).containsExactly("no-test-file")
        assertThat(notes.single()).contains("Kotlin", "Go").doesNotContain("toml")
        assertThat(found).isEmpty()
    }

    @Test
    fun `the note of a scan without a test file names one language alone, and none for languages without tests`() {
        repository.write("README.md", "x\n")
        repository.commit()

        val one = Scanner(repository.root, Config.EMPTY, languages = listOf(KotlinLanguage())).scan(null).notes
        val none = Scanner(repository.root, Config.EMPTY, languages = listOf(CommentLanguages.YAML)).scan(null).notes

        assertThat(OutputRows.kinds((one + none).joinToString("\n"))).containsExactly("no-test-file", "no-test-file")
        assertThat(valuesIn(one.single(), "Kotlin", "[tests] include")).containsExactly("Kotlin", "[tests] include")
        assertThat(one.single()).doesNotContain(", and Kotlin")
        assertThat(valuesIn(none.single(), "Kotlin", "[tests] include")).isEmpty()
    }

    @Test
    fun `reports an error with its rule and line`() {
        assertThat(scan("fun a() {\n    Thread.sleep(1)\n}\n").lines()).containsExactly("fixed-wait" to 2)
    }

    @Test
    fun `ignores code in comments and string literals`() {
        assertThat(scan("// Thread.sleep(1)\nval s = \"Thread.sleep(1)\"\n").errors).isEmpty()
    }

    @Test
    fun `accepts a suppression comment with a reason on the line or above it`() {
        val text =
            "fun a() {\n    Thread.sleep(1) // code-slop: allow fixed-wait the clock of the fake has no hook\n" +
                "    // code-slop: allow fixed-wait the fake server answers late on purpose\n    Thread.sleep(2)\n}\n"

        assertThat(scan(text).errors).isEmpty()
    }

    @Test
    fun `covers the block that follows a suppression comment`() {
        val text =
            "// code-slop: allow fixed-wait waits for the timer of the library\n@Suppress(\"x\")\nfun a() {\n" +
                "    Thread.sleep(1)\n    Thread.sleep(2)\n}\nfun b() {\n    Thread.sleep(3)\n}\n"

        assertThat(scan(text).lines()).containsExactly("fixed-wait" to 8)
    }

    @Test
    fun `refuses a suppression comment without a reason or with an unknown rule`() {
        val text =
            "fun a() {\n    Thread.sleep(1) // code-slop: allow fixed-wait\n" +
                "    // code-slop: allow X99 some reason here\n}\n"

        assertThat(scan(text).lines()).containsExactly(
            "fixed-wait" to 2,
            Scanner.SUPPRESSION_COMMENT to 2,
            Scanner.SUPPRESSION_COMMENT to 3
        )
    }

    @Test
    fun `parses the suppression comment as the comment check does, after the prefix that the repository sets`() {
        val text =
            "fun a() {\n    Thread.sleep(1) // ADR-024 code-slop: allow fixed-wait the fake clock has no hook\n" +
                "    Thread.sleep(2) // code-slop: allow fixed-wait the fake clock has no hook\n" +
                "    Thread.sleep(3) // Waits. code-slop: allow fixed-wait the fake clock has no hook\n}\n"
        val after = Config(mapOf("suppressions" to mapOf("after" to listOf("ADR-\\d{3} "))))

        val prefixed = scan(text, after).lines()
        val plain = scan(text).lines()

        assertThat(prefixed).containsExactly(
            "fixed-wait" to 3,
            Scanner.SUPPRESSION_COMMENT to 3,
            "fixed-wait" to 4,
            Scanner.SUPPRESSION_COMMENT to 4
        )
        assertThat(plain).containsExactly(
            "fixed-wait" to 2,
            Scanner.SUPPRESSION_COMMENT to 2,
            "fixed-wait" to 4,
            Scanner.SUPPRESSION_COMMENT to 4
        )
    }

    @Test
    fun `covers the whole file with allow-file`() {
        val text =
            "// code-slop: allow-file fixed-wait the file tests timeouts of a real server\nfun a() {\n" +
                "    Thread.sleep(1)\n}\n"

        assertThat(scan(text).errors).isEmpty()
    }

    @Test
    fun `tolerates the errors that the baseline allows and fails on more`() {
        val text = "fun a() {\n    Thread.sleep(1)\n    Thread.sleep(2)\n}\n"
        repository.write(path, text)
        val scanner = Scanner(repository.root, Config.EMPTY)

        val within = scanner.scan(listOf(path), Baseline(mapOf(Baseline.Key("fixed-wait", path) to 2)))
        val over = scanner.scan(listOf(path), Baseline(mapOf(Baseline.Key("fixed-wait", path) to 1)))

        assertThat(within.errors).isEmpty()
        assertThat(within.tolerated).hasSize(2)
        assertThat(over.lines()).containsExactly("fixed-wait" to 2, "fixed-wait" to 3)
    }

    @Test
    fun `reports a baseline entry above the current count in a full scan`() {
        repository.write(path, "fun a() {\n    Thread.sleep(1)\n}\n")

        val result =
            Scanner(repository.root, Config.EMPTY).scan(
                null,
                Baseline(
                    mapOf(Baseline.Key("fixed-wait", path) to 2)
                )
            )

        assertThat(result.errors).isEmpty()
        assertThat(result.baselineIssues.map { it.path to it.kind })
            .containsExactly(Baseline.DEFAULT_PATH to "stale-baseline-entry")
    }

    @Test
    fun `needs a reason to turn a rule off or to exclude files from it, and names the reason`() {
        val rules =
            mapOf(
                "fixed-wait" to mapOf("enabled" to false),
                "neverfail-test" to mapOf("exclude" to listOf("legacy/**")),
                "flaky-test" to mapOf("enabled" to false, "reason" to "ADR-012 the models check nothing"),
                "fragile-test" to mapOf("min-words" to 2L)
            )
        repository.write(path, "fun a() {\n    Thread.sleep(1)\n}\n")

        val result = Scanner(repository.root, Config(mapOf("rules" to rules))).scan(null)

        assertThat(result.errors).isEmpty()
        assertThat(
            result.configIssues.map { it.kind }
        ).containsExactly("variation-in-rules-table", "setting-without-reason")
        assertThat(result.configIssues.map { it.message }).satisfiesExactly(
            { assertThat(it).contains("fixed-wait") },
            { assertThat(it).contains("neverfail-test") }
        )
        assertThat(result.notes).anyMatch { "flaky-test" in it && "ADR-012 the models check nothing" in it }
    }

    @Test
    fun `refuses a key of the table rules that names no rule ID and turns off a rule with its reason`() {
        val off = mapOf("enabled" to false, "reason" to "real timers")
        val rules = mapOf("define-abbreviations" to off, "flaky-test" to off)
        repository.write(path, "fun a() {\n    Thread.sleep(1)\n}\n")

        val result = Scanner(repository.root, Config(mapOf("rules" to rules))).scan(null)

        assertThat(result.errors).isEmpty()
        assertThat(
            result.configIssues.map { it.path to it.kind }
        ).containsExactly("code-slop.toml" to "unknown-rule-id")
        assertThat(result.configIssues.single().message).contains("define-abbreviations")
    }

    @Test
    fun `turns a rule off for some files`() {
        val config =
            Config(
                mapOf(
                    "rules" to
                        mapOf("flaky-test" to mapOf("exclude" to listOf("src/test/**"), "reason" to "real timers"))
                )
            )

        val result = scan("fun a() {\n    Thread.sleep(1)\n}\n", config)

        assertThat(result.errors).isEmpty()
        assertThat(result.configIssues).isEmpty()
    }

    @Test
    fun `skips files that are no tests`() {
        repository.write("src/main/kotlin/A.kt", "fun a() {\n    Thread.sleep(1)\n}\n")

        assertThat(Scanner(repository.root, Config.EMPTY).scan(listOf("src/main/kotlin/A.kt")).errors).isEmpty()
    }

    @Test
    fun `scans the tracked and new test files of the repository`() {
        repository.write(path, "fun a() {\n    Thread.sleep(1)\n}\n")
        repository.write(
            "other_test.go",
            "package x\n\nimport \"time\"\n\nfunc TestX(t *testing.T) {\n\ttime.Sleep(1)\n}\n"
        )

        assertThat(
            Scanner(repository.root, Config.EMPTY).scan(null).errors.map {
                it.path
            }
        ).containsExactlyInAnyOrder(path, "other_test.go")
    }

    private fun scanFile(
        file: String,
        text: String
    ): List<Pair<String, Int>> {
        repository.write(file, text)
        return Scanner(repository.root, Config.EMPTY).scan(listOf(file)).errors.map { it.rule to it.line }
    }

    @Test
    fun `reports a fixed sleep in a loop that counts and not in a loop that waits for a condition`() {
        val text =
            "fun a() {\n    repeat(3) {\n        Thread.sleep(1000)\n    }\n" +
                "    while (!ready()) {\n        Thread.sleep(10)\n    }\n}\n"

        assertThat(scanFile(path, text)).containsExactly("fixed-wait" to 3)
    }

    @Test
    fun `reports a disabled test with a blank reason`() {
        val text =
            "import org.junit.jupiter.api.Disabled\n\n@Disabled(\" \")\nfun a() {\n}\n\n" +
                "@Disabled(\"waits for issue 42\")\nfun b() {\n}\n"

        assertThat(scanFile(path, text)).containsExactly("neverfail-test" to 3)
    }

    @Test
    fun `reports a retry of bats and a conditional in the middle only for an old Bash`() {
        val text =
            "BATS_TEST_RETRIES=2\n\n# bats test_tags=bats:focus\n@test \"works\" {\n    run deploy\n" +
                $$"    [[ $output == *done* ]]\n    [[ $output != *E:* ]] || false\n    [ \"$status\" -eq 0 ]\n}\n"

        assertThat(scanFile("tests/a.bats", text)).containsExactly("flaky-test" to 1)
    }

    @Test
    fun `skips only the generated directories that the language declares at the root`() {
        val sleep = "fun a() {\n    Thread.sleep(1)\n}\n"
        val paths =
            listOf(
                "src/test/kotlin/demo/vendor/VendorTest.kt",
                "src/test/kotlin/demo/build/BuildTest.kt",
                "build/generated/src/test/kotlin/GeneratedTest.kt",
                "web/node_modules/lib/a.test.ts"
            )
        paths.forEach { repository.write(it, sleep) }

        val scanned = Scanner(repository.root, Config.EMPTY).files.tests(paths)

        assertThat(scanned).containsExactly(paths[0], paths[1])
    }

    @Test
    fun `scans the files on disk outside a Git working tree and fails for a missing root`(
        @TempDir plain: Path
    ) {
        Files.createDirectories(plain.resolve("src/test/kotlin"))
        Files.writeString(plain.resolve(path), "fun a() {\n    Thread.sleep(1)\n}\n")
        Files.createDirectories(plain.resolve("build/tmp"))
        Files.writeString(plain.resolve("build/tmp/OldTest.kt"), "fun a() {\n    Thread.sleep(1)\n}\n")

        val onDisk = Scanner(plain, Config.EMPTY).scan(null)
        val given = Scanner(plain, Config.EMPTY).scan(listOf(path))
        val missing = Scanner(plain.resolve("missing"), Config.EMPTY).scan(null)
        repository.write(path, "fun a() {\n    Thread.sleep(1)\n}\n")
        val tracked = Scanner(repository.root, Config.EMPTY).scan(null)

        assertThat(onDisk.lines()).containsExactly("fixed-wait" to 2)
        assertThat(OutputRows.kinds(onDisk.notes.joinToString("\n"))).contains("files-read-outside-git")
        assertThat(OutputRows.kinds((given.notes + tracked.notes).joinToString("\n")))
            .hasSize(2)
            .doesNotContain("files-read-outside-git")
        assertThat(OutputRows.placesAndKinds(missing.failures.joinToString("\n")))
            .containsExactly("${plain.resolve("missing")}" to "invalid-root")
    }

    @Test
    fun `reports a rule once per line where the detectors of two profiles find it`() {
        val text = "import { test } from \"node:test\"; test.skip(\"first\", () => {});\n"
        repository.write("package.json", "{ \"devDependencies\": { \"vitest\": \"3.2.4\" } }\n")

        assertThat(scanFile("a.test.ts", text)).containsExactly("neverfail-test" to 1)
    }

    @Test
    fun `keeps each finding of one detector on a line`() {
        repository.write(
            "src/app.ts",
            "export const a = \"The amount must not be negative\";\n" +
                "export const b = \"The cart holds too many items\";\n"
        )
        val text =
            "import { expect, test } from \"vitest\";\n" +
                "test(\"a\", () => { expect(a).toBe(\"The amount must not be negative\"); " +
                "expect(b).toBe(\"The cart holds too many items\"); });\n"

        assertThat(scanFile("b.test.ts", text)).containsExactly(
            "fragile-test" to 2,
            "fragile-test" to 2
        )
    }

    @Test
    fun `accepts a test function with an expression body that declares Unit`() {
        val text =
            "import org.junit.jupiter.api.Test\n\nclass ATest {\n    @Test\n    fun a(): Unit = check(1 < 2)\n\n" +
                "    @Test\n    fun b(): Int = 1\n}\n"

        assertThat(scanFile(path, text)).containsExactly("neverfail-test" to 8)
    }

    @Test
    fun `ends a function of a bats test whose brace opens on the next line`() {
        val text =
            "@test \"a\" {\n    helper()\n    {\n        echo x\n    }\n    run deploy\n" +
                $$"    [ \"$status\" -eq 0 ] && [ \"$output\" = x ]\n    true\n}\n"

        assertThat(scanFile("tests/a.bats", text)).containsExactly("neverfail-test" to 7)
    }

    @Test
    fun `accepts an assertion that a test returns in parentheses on the next line`() {
        val text =
            "import { test, expect } from \"@playwright/test\";\n\ntest(\"a\", ({ page }) => {\n    return (\n" +
                "        expect(page.getByText(\"x\")).toBeVisible()\n    );\n});\n"

        assertThat(scanFile("e2e/a.spec.ts", text)).isEmpty()
    }

    @Test
    @Timeout(value = HANG_SECONDS, unit = TimeUnit.SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    fun `finds the loops of a long file in one pass`() {
        repository.write("tests/long.bats", "@test \"x\" {\n" + "  sleep 1\n".repeat(LINES) + "}\n")
        repository.write(path, "fun a() {\n" + "    Thread.sleep(1)\n".repeat(LINES) + "}\n")

        val [result, work] =
            withCpuTime { Scanner(repository.root, Config.EMPTY).scan(listOf("tests/long.bats", path)) }

        assertThat(result.errors).hasSize(2 * LINES)
        assertThat(work).isLessThan(Duration.ofSeconds(LINEAR_SECONDS))
    }

    private companion object {
        const val LINES = 20_000
        const val LINEAR_SECONDS = 20L
    }

    @Test
    fun `puts the findings of heuristic detectors into the warnings`() {
        val result = scan("fun a() {\n    runCatching { golden.writeText(render()) }\n    val now = Instant.now()\n}\n")

        assertThat(result.errors).isEmpty()
        assertThat(result.candidates.map { it.rule to it.line }).containsExactly(
            "neverfail-test" to 2,
            "production-logic-in-test" to 2,
            "flaky-test" to 3
        )
    }

    @Test
    fun `runs a detector only where its profile applies`() {
        val disabled = "@Disabled\n@Test\nfun a() {\n}\n"

        assertThat(scan(disabled).errors).isEmpty()
        assertThat(
            scan("import org.junit.jupiter.api.Disabled\n$disabled").lines()
        ).containsExactly("neverfail-test" to 2)
    }

    @Test
    fun `turns a rule off`() {
        val config = Config(mapOf("rules" to mapOf("flaky-test" to mapOf("enabled" to false))))
        val enabled = Config(mapOf("rules" to mapOf("flaky-test" to mapOf("enabled" to true))))

        assertThat(scan("fun a() {\n    Thread.sleep(1)\n}\n", config).errors).isEmpty()
        assertThat(scan("fun a() {\n    Thread.sleep(1)\n}\n", enabled).lines()).containsExactly("fixed-wait" to 2)
    }

    @Test
    fun `sorts the errors by file, line, and rule`() {
        repository.write("src/test/kotlin/BTest.kt", "fun b() {\n    Thread.sleep(1)\n}\n")
        repository.write(
            path,
            "fun a() {\n    field.isAccessible = true\n    field.isAccessible = true; Thread.sleep(2)\n}\n"
        )

        val result =
            Scanner(repository.root, Config.EMPTY).scan(listOf("src/test/kotlin/BTest.kt", path), Baseline(emptyMap()))

        assertThat(result.errors.map { Triple(it.path, it.line, it.rule) }).containsExactly(
            Triple(path, 2, "testing-implementation-details"),
            Triple(path, 3, "fixed-wait"),
            Triple(path, 3, "testing-implementation-details"),
            Triple("src/test/kotlin/BTest.kt", 2, "fixed-wait")
        )
    }

    @Test
    fun `reports a stale baseline entry only in a full scan`() {
        repository.write(path, "fun a() {\n}\n")
        val baseline =
            Baseline(
                mapOf(
                    Baseline.Key("fixed-wait", path) to 1,
                    Baseline.Key("neverfail-test", path) to 0
                )
            )
        val scanner = Scanner(repository.root, Config.EMPTY)

        val named = scanner.scan(listOf(path), baseline).baselineIssues
        val full = scanner.scan(null, baseline).baselineIssues

        assertThat(named).isEmpty()
        assertThat(full.map { it.path to it.kind }).containsExactly("code-slop-baseline.csv" to "stale-baseline-entry")
        assertThat(full.single().message.words()).contains("1", "fixed-wait", path, "0")
    }

    @Test
    fun `counts the errors per rule and file without the baseline`() {
        repository.write(path, "fun a() {\n    Thread.sleep(1)\n    Thread.sleep(2)\n}\n")
        repository.write(Baseline.DEFAULT_PATH, "rule,file,count\nfixed-wait,$path,2\n")

        assertThat(
            Scanner(repository.root, Config.EMPTY).counts().errors
        ).containsExactly(entry(Baseline.Key("fixed-wait", path), 2))
    }

    @Test
    fun `reads the baseline from the configured path`() {
        val config = Config(mapOf("tests" to mapOf("baseline" to ".claude/code-slop/baseline.csv")))
        repository.write(".claude/code-slop/baseline.csv", "rule,file,count\nfixed-wait,$path,1\n")

        val result = scan("fun a() {\n    Thread.sleep(1)\n}\n", config)

        assertThat(result.errors).isEmpty()
        assertThat(result.tolerated.map { it.rule to it.line }).containsExactly("fixed-wait" to 2)
    }

    @Test
    fun `fails on a test file that it cannot read`() {
        val result = Scanner(repository.root, Config.EMPTY).scan(listOf(path))

        assertThat(OutputRows.placesAndKinds(result.failures.joinToString("\n")))
            .containsExactly(path to "unreadable-test-file")
    }

    @Test
    fun `skips a test file that is a symbolic link with a note, and one that a full scan finds deleted`() {
        val link = "src/test/kotlin/LinkTest.kt"
        val deleted = "src/test/kotlin/DeletedTest.kt"
        repository.write(path, "fun a() {\n    Thread.sleep(1)\n}\n")
        repository.write(deleted, "fun b() {\n    Thread.sleep(1)\n}\n")
        Files.createSymbolicLink(repository.root.resolve(link), repository.root.resolve(path))
        repository.commit()
        Files.delete(repository.root.resolve(deleted))

        val full = Scanner(repository.root, Config.EMPTY).scan(null)
        val named = Scanner(repository.root, Config.EMPTY).scan(listOf(link, deleted))

        assertThat(full.errors.map { it.path }).containsExactly(path)
        assertThat(full.failures).isEmpty()
        assertThat(OutputRows.placesAndKinds(full.notes.joinToString("\n"))).contains(link to "skipped-symbolic-link")
        assertThat(named.errors).isEmpty()
        assertThat(OutputRows.placesAndKinds(named.failures.joinToString("\n")))
            .containsExactly(deleted to "unreadable-test-file")
        assertThat(OutputRows.placesAndKinds(named.notes.joinToString("\n"))).contains(link to "skipped-symbolic-link")
    }

    @Test
    fun `reports prose in an assertion as a warning`() {
        val prose = "the cart holds three items and no more"
        val result = scan("fun a() {\n    assertThat(text()).isEqualTo(\"$prose\")\n}\n")

        assertThat(result.errors).isEmpty()
        assertThat(result.candidates.map { it.rule to it.line }).containsExactly("fragile-test" to 2)
    }

    @Test
    fun `gives the detectors the root, the configuration, and the test files of the scan`() {
        val config = Config(mapOf("tests" to mapOf("include" to listOf("checks/*.kt"))))
        val seen = mutableListOf<ScanContext>()
        val recorder =
            object : Detector {
                override val rule = "fixed-wait"
                override val profile = Detector.ANY

                override fun detect(
                    file: SourceFile,
                    context: ScanContext
                ): List<DetectorIssue> {
                    seen += context
                    return listOf(DetectorIssue(1, "seen"))
                }
            }
        repository.write("checks/Rules.kt", "val a = 1\n")

        val result = Scanner(repository.root, config, detectors = listOf(recorder)).scan(listOf("checks/Rules.kt"))

        assertThat(
            result.errors.map { Triple(it.rule, it.line, it.message) }
        ).containsExactly(Triple("fixed-wait", 1, "seen"))
        assertThat(seen.single().root).isEqualTo(repository.root)
        assertThat(seen.single().config).isSameAs(config)
        assertThat(seen.single().testFiles.isTest("checks/Rules.kt")).isTrue()
    }

    private fun timeIssues(): Map<String, List<Pair<String, Int>>> {
        val result = Scanner(repository.root, Config.EMPTY).scan(null)
        return listOf(result.errors, result.tolerated, result.candidates, result.reported)
            .flatten()
            .filter { it.rule in setOf("fixed-wait", "flaky-test") }
            .groupBy({ it.path }, { it.rule to it.line })
    }

    @Test
    fun `skips the detectors of a sleep and of the clock in a helper that a bats test loads, but not in a test`() {
        val body = "  sleep 2\n  ( sleep 1; unlock ) &\n  now=$(date +%s)\n  ((SECONDS < 10))\n"
        repository.write("tests/a.bats", "setup() {\n  load helper\n}\n@test \"x\" {\n  run deploy\n}\n")
        repository.write("tests/helper.bash", "wait_up() {\n$body}\n")
        repository.write("tests/b.bats", "@test \"y\" {\n$body}\n")

        val issues = timeIssues()

        assertThat(issues.keys).containsExactly("tests/b.bats")
        assertThat(issues.getValue("tests/b.bats"))
            .containsExactlyInAnyOrder("fixed-wait" to 2, "fixed-wait" to 3, "flaky-test" to 4, "flaky-test" to 5)
    }

    @Test
    fun `skips the detectors of a sleep and of the clock in a fake that a TypeScript test imports, not in a test`() {
        val body =
            "  await new Promise((resolve) => setTimeout(resolve, 500))\n  setTimeout(() => server.close(), 100)\n" +
                "  return Date.now()\n"
        val test = "import { wait } from './fake'\n\ntest('x', async () => {\n  await wait()\n})\n"
        repository.write("test/a.test.ts", test)
        repository.write("test/fake.ts", "export async function wait() {\n$body}\n")
        repository.write("test/b.test.ts", "test('y', async () => {\n$body})\n")

        val issues = timeIssues()

        assertThat(issues.keys).containsExactly("test/b.test.ts")
        assertThat(issues.getValue("test/b.test.ts"))
            .containsExactlyInAnyOrder("fixed-wait" to 2, "fixed-wait" to 3, "flaky-test" to 4)
    }

    @Test
    fun `takes each detector of a sleep as a stand-in, also in a language whose tests load no files`() {
        val sleeps = Detectors.all.filter { it.rule == "fixed-wait" }

        assertThat(sleeps.map { it.javaClass.simpleName })
            .contains("GoSleep", "JvmSleep", "XctestSleep", "XctestDelayedAction")
        assertThat(sleeps.filterNot { it.standIn }).isEmpty()
    }

    @Test
    fun `scans a test and its helper as the one source file that the scan holds for each path`() {
        val scanned = mutableMapOf<String, Pair<SourceFile, ScanContext>>()
        val recorder =
            object : Detector {
                override val rule = "neverfail-test"
                override val profile = Detector.ANY

                override fun detect(
                    file: SourceFile,
                    context: ScanContext
                ): List<DetectorIssue> {
                    scanned[file.path] = file to context
                    return emptyList()
                }
            }
        repository.write("tests/a.bats", "setup() {\n  load helper\n}\n@test \"x\" {\n  run true\n  check_ok\n}\n")
        repository.write("tests/helper.bash", $$"check_ok() {\n  [ \"$status\" -eq 0 ]\n}\n")

        Scanner(repository.root, Config.EMPTY, detectors = listOf(recorder)).scan(null)

        val [test, context] = scanned.getValue("tests/a.bats")
        assertThat(context.functions.loaders("tests/helper.bash", test.language).single()).isSameAs(test)
        assertThat(context.sources.of("tests/a.bats", test.language, "")).isSameAs(test)
        assertThat(scanned.getValue("tests/helper.bash").first)
            .isSameAs(context.sources.of("tests/helper.bash", test.language))
    }
}

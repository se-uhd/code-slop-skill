package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.support.withCpuTime
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.entry
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration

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

        assertThat(notes).singleElement().asString().contains("not find a test file", "Kotlin", "Go")
        assertThat(found).isEmpty()
    }

    @Test
    fun `reports an error with its rule and line`() {
        assertThat(scan("fun a() {\n    Thread.sleep(1)\n}\n").lines()).containsExactly("fixed-sleep" to 2)
    }

    @Test
    fun `ignores code in comments and string literals`() {
        assertThat(scan("// Thread.sleep(1)\nval s = \"Thread.sleep(1)\"\n").errors).isEmpty()
    }

    @Test
    fun `accepts an exemption comment with a reason on the line or above it`() {
        val text =
            "fun a() {\n    Thread.sleep(1) // code-slop: allow fixed-sleep the clock of the fake has no hook\n" +
                "    // code-slop: allow fixed-sleep the fake server answers late on purpose\n    Thread.sleep(2)\n}\n"

        assertThat(scan(text).errors).isEmpty()
    }

    @Test
    fun `covers the block that follows an exemption comment`() {
        val text =
            "// code-slop: allow fixed-sleep waits for the timer of the library\n@Suppress(\"x\")\nfun a() {\n" +
                "    Thread.sleep(1)\n    Thread.sleep(2)\n}\nfun b() {\n    Thread.sleep(3)\n}\n"

        assertThat(scan(text).lines()).containsExactly("fixed-sleep" to 8)
    }

    @Test
    fun `refuses an exemption comment without a reason or with an unknown rule`() {
        val text =
            "fun a() {\n    Thread.sleep(1) // code-slop: allow fixed-sleep\n" +
                "    // code-slop: allow X99 some reason here\n}\n"

        assertThat(scan(text).lines()).containsExactly(
            Scanner.EXEMPTION_COMMENT to 2,
            "fixed-sleep" to 2,
            Scanner.EXEMPTION_COMMENT to 3
        )
    }

    @Test
    fun `parses the exemption comment as the comment check does, after the prefix that the repository sets`() {
        val text =
            "fun a() {\n    Thread.sleep(1) // ADR-024 code-slop: allow fixed-sleep the fake clock has no hook\n" +
                "    Thread.sleep(2) // code-slop: allow fixed-sleep the fake clock has no hook\n" +
                "    Thread.sleep(3) // Waits. code-slop: allow fixed-sleep the fake clock has no hook\n}\n"
        val after = Config(mapOf("exemptions" to mapOf("after" to listOf("ADR-\\d{3} "))))

        val prefixed = scan(text, after).lines()
        val plain = scan(text).lines()

        assertThat(prefixed).containsExactly(
            Scanner.EXEMPTION_COMMENT to 3,
            "fixed-sleep" to 3,
            Scanner.EXEMPTION_COMMENT to 4,
            "fixed-sleep" to 4
        )
        assertThat(plain).containsExactly(
            Scanner.EXEMPTION_COMMENT to 2,
            "fixed-sleep" to 2,
            Scanner.EXEMPTION_COMMENT to 4,
            "fixed-sleep" to 4
        )
    }

    @Test
    fun `covers the whole file with allow-file`() {
        val text =
            "// code-slop: allow-file fixed-sleep the file tests timeouts of a real server\nfun a() {\n" +
                "    Thread.sleep(1)\n}\n"

        assertThat(scan(text).errors).isEmpty()
    }

    @Test
    fun `tolerates the errors that the baseline allows and fails on more`() {
        val text = "fun a() {\n    Thread.sleep(1)\n    Thread.sleep(2)\n}\n"
        repository.write(path, text)
        val scanner = Scanner(repository.root, Config.EMPTY)

        val within = scanner.scan(listOf(path), Baseline(mapOf(Baseline.Key("fixed-sleep", path) to 2)))
        val over = scanner.scan(listOf(path), Baseline(mapOf(Baseline.Key("fixed-sleep", path) to 1)))

        assertThat(within.errors).isEmpty()
        assertThat(within.tolerated).hasSize(2)
        assertThat(over.lines()).containsExactly("fixed-sleep" to 2, "fixed-sleep" to 3)
    }

    @Test
    fun `reports a baseline entry above the current count in a full scan`() {
        repository.write(path, "fun a() {\n    Thread.sleep(1)\n}\n")

        val result =
            Scanner(repository.root, Config.EMPTY).scan(
                null,
                Baseline(
                    mapOf(Baseline.Key("fixed-sleep", path) to 2)
                )
            )

        assertThat(result.errors).isEmpty()
        assertThat(result.baselineViolations).hasSize(1)
    }

    @Test
    fun `needs a reason to turn a rule off or to exclude files from it, and names the reason`() {
        val rules =
            mapOf(
                "fixed-sleep" to mapOf("enabled" to false),
                "skip-without-reason" to mapOf("exclude" to listOf("legacy/**")),
                "always-passing-test" to mapOf("enabled" to false, "reason" to "ADR-012 the models check nothing"),
                "runner-skips-test-form" to mapOf("min-words" to 2L)
            )
        repository.write(path, "fun a() {\n    Thread.sleep(1)\n}\n")

        val result = Scanner(repository.root, Config(mapOf("tests" to mapOf("rules" to rules)))).scan(null)

        assertThat(result.errors).isEmpty()
        assertThat(result.configViolations).hasSize(2).allMatch { "fixed-sleep" in it || "skip-without-reason" in it }
        assertThat(result.notes).anyMatch { "always-passing-test" in it && "ADR-012 the models check nothing" in it }
    }

    @Test
    fun `refuses a table of tests rules for a rule of another catalog and keeps its findings`() {
        val off = mapOf("enabled" to false, "reason" to "real timers")
        val rules = mapOf("define-abbreviations" to off, "fixed-sleep" to off)
        repository.write(path, "fun a() {\n    Thread.sleep(1)\n}\n")

        val result = Scanner(repository.root, Config(mapOf("tests" to mapOf("rules" to rules)))).scan(null)

        assertThat(result.errors).isEmpty()
        assertThat(result.configViolations).containsExactly(
            "code-slop.toml: [tests.rules.define-abbreviations] does not name a rule of the test scanner."
        )
    }

    @Test
    fun `turns a rule off for some files`() {
        val config =
            Config(
                mapOf(
                    "tests" to
                        mapOf(
                            "rules" to
                                mapOf(
                                    "fixed-sleep" to
                                        mapOf("exclude" to listOf("src/test/**"), "reason" to "real timers")
                                )
                        )
                )
            )

        val result = scan("fun a() {\n    Thread.sleep(1)\n}\n", config)

        assertThat(result.errors).isEmpty()
        assertThat(result.configViolations).isEmpty()
    }

    @Test
    fun `skips files that are no tests`() {
        repository.write("src/main/kotlin/A.kt", "fun a() {\n    Thread.sleep(1)\n}\n")

        assertThat(Scanner(repository.root, Config.EMPTY).scan(listOf("src/main/kotlin/A.kt")).errors).isEmpty()
    }

    @Test
    fun `scans the tracked and new test files of the repository`() {
        repository.write(path, "fun a() {\n    Thread.sleep(1)\n}\n")
        repository.write("other_test.go", "package x\n\nfunc Testx(t *testing.T) {\n}\n")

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

        assertThat(scanFile(path, text)).containsExactly("fixed-sleep" to 3)
    }

    @Test
    fun `reports a disabled test whose reason has fewer than two words`() {
        val text =
            "import org.junit.jupiter.api.Disabled\n\n@Disabled(\"x\")\nfun a() {\n}\n\n" +
                "@Disabled(\"waits for issue 42\")\nfun b() {\n}\n"

        assertThat(scanFile(path, text)).containsExactly("skip-without-reason" to 3)
    }

    @Test
    fun `reports a retry and a focused test of bats, and a conditional in the middle only for an old Bash`() {
        val text =
            "BATS_TEST_RETRIES=2\n\n# bats test_tags=bats:focus\n@test \"works\" {\n    run deploy\n" +
                $$"    [[ $output == *done* ]]\n    [[ $output != *E:* ]] || false\n    [ \"$status\" -eq 0 ]\n}\n"

        assertThat(scanFile("tests/a.bats", text)).containsExactly("retry-hides-flaky-test" to 1, "focused-test" to 3)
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

        assertThat(onDisk.lines()).containsExactly("fixed-sleep" to 2)
        assertThat(onDisk.notes).anyMatch { "Git" in it }
        assertThat(given.notes + tracked.notes).hasSize(2).noneMatch { "Git" in it }
        assertThat(missing.failures).hasSize(1)
    }

    @Test
    fun `skips a generated test file, by the comment of Go or by the tag generated in its first lines`() {
        val sleeps = "func TestA(t *testing.T) {\n\ttime.Sleep(time.Second)\n}\n"
        val go = "// Code generated by mockgen. DO NOT EDIT.\n\npackage app\n\n$sleeps"
        val late = "package app\n\n// Code generated by mockgen. DO NOT EDIT.\n$sleeps"
        val tagged = "/*\n * @generated by the build\n */\nfun a() {\n    Thread.sleep(1)\n}\n"
        val mail = "fun a() {\n    send(\"me@generated.example\")\n    Thread.sleep(1)\n}\n"

        assertThat(scanFile("internal/app/a_test.go", go)).isEmpty()
        assertThat(scanFile("internal/app/b_test.go", late)).containsExactly("fixed-sleep" to 5)
        assertThat(scanFile(path, tagged)).isEmpty()
        assertThat(scanFile(path, mail)).containsExactly("fixed-sleep" to 3)
    }

    @Test
    fun `reports a rule once per line where the detectors of two profiles find it`() {
        val text = "import { test } from \"node:test\"; test.only(\"first\", () => {});\n"
        repository.write("package.json", "{ \"devDependencies\": { \"vitest\": \"3.2.4\" } }\n")

        assertThat(scanFile("a.test.ts", text)).containsExactly("focused-test" to 1)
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
            "repeats-production-text" to 2,
            "repeats-production-text" to 2
        )
    }

    @Test
    fun `accepts a test function with an expression body that declares Unit`() {
        val text =
            "import org.junit.jupiter.api.Test\n\nclass ATest {\n    @Test\n    fun a(): Unit = check(1 < 2)\n\n" +
                "    @Test\n    fun b(): Int = 1\n}\n"

        assertThat(scanFile(path, text)).containsExactly("runner-skips-test-form" to 8)
    }

    @Test
    fun `ends a function of a bats test whose brace opens on the next line`() {
        val text =
            "@test \"a\" {\n    helper()\n    {\n        echo x\n    }\n    run deploy\n" +
                $$"    [ \"$status\" -eq 0 ] && [ \"$output\" = x ]\n    true\n}\n"

        assertThat(scanFile("tests/a.bats", text)).containsExactly("ignored-check-status" to 7)
    }

    @Test
    fun `accepts an assertion that a test returns in parentheses on the next line`() {
        val text =
            "import { test, expect } from \"@playwright/test\";\n\ntest(\"a\", ({ page }) => {\n    return (\n" +
                "        expect(page.getByText(\"x\")).toBeVisible()\n    );\n});\n"

        assertThat(scanFile("e2e/a.spec.ts", text)).isEmpty()
    }

    @Test
    @Timeout(HANG_SECONDS)
    fun `finds the loops of a long file in one pass`() {
        repository.write("tests/long.bats", "@test \"x\" {\n" + "  sleep 1\n".repeat(LINES) + "}\n")
        repository.write(path, "fun a() {\n" + "    Thread.sleep(1)\n".repeat(LINES) + "}\n")

        val (result, work) =
            withCpuTime { Scanner(repository.root, Config.EMPTY).scan(listOf("tests/long.bats", path)) }

        assertThat(result.errors).hasSize(2 * LINES)
        assertThat(work).isLessThan(Duration.ofSeconds(LINEAR_SECONDS))
    }

    private companion object {
        const val LINES = 20_000
        const val LINEAR_SECONDS = 20L
        const val HANG_SECONDS = 120L
    }

    @Test
    fun `puts the findings of heuristic detectors into the candidates`() {
        val result = scan("fun a() {\n    runCatching { golden.writeText(render()) }\n    val now = Instant.now()\n}\n")

        assertThat(result.errors).isEmpty()
        assertThat(result.candidates.map { it.rule to it.line }).containsExactly(
            "rewrites-own-expected-output" to 2,
            "swallowed-failure" to 2,
            "uncontrolled-clock-or-locale" to 3
        )
    }

    @Test
    fun `runs a detector only where its profile applies`() {
        val disabled = "@Disabled\n@Test\nfun a() {\n}\n"

        assertThat(scan(disabled).errors).isEmpty()
        assertThat(
            scan("import org.junit.jupiter.api.Disabled\n$disabled").lines()
        ).containsExactly("skip-without-reason" to 2)
    }

    @Test
    fun `turns a rule off`() {
        val config = Config(mapOf("tests" to mapOf("rules" to mapOf("fixed-sleep" to mapOf("enabled" to false)))))
        val enabled = Config(mapOf("tests" to mapOf("rules" to mapOf("fixed-sleep" to mapOf("enabled" to true)))))

        assertThat(scan("fun a() {\n    Thread.sleep(1)\n}\n", config).errors).isEmpty()
        assertThat(scan("fun a() {\n    Thread.sleep(1)\n}\n", enabled).lines()).containsExactly("fixed-sleep" to 2)
    }

    @Test
    fun `sorts the errors by file, line, and rule`() {
        repository.write("src/test/kotlin/BTest.kt", "fun b() {\n    Thread.sleep(1)\n}\n")
        repository.write(path, "fun a() {\n    Thread.sleep(1)\n    field.isAccessible = true; Thread.sleep(2)\n}\n")

        val result =
            Scanner(repository.root, Config.EMPTY).scan(listOf("src/test/kotlin/BTest.kt", path), Baseline(emptyMap()))

        assertThat(result.errors.map { Triple(it.path, it.line, it.rule) }).containsExactly(
            Triple(path, 2, "fixed-sleep"),
            Triple(path, 3, "fixed-sleep"),
            Triple(path, 3, "reaches-into-internals"),
            Triple("src/test/kotlin/BTest.kt", 2, "fixed-sleep")
        )
    }

    @Test
    fun `reports a stale baseline entry only in a full scan`() {
        repository.write(path, "fun a() {\n}\n")
        val baseline =
            Baseline(
                mapOf(
                    Baseline.Key("fixed-sleep", path) to 1,
                    Baseline.Key("always-passing-test", path) to 0
                )
            )
        val scanner = Scanner(repository.root, Config.EMPTY)

        assertThat(scanner.scan(listOf(path), baseline).baselineViolations).isEmpty()
        assertThat(scanner.scan(null, baseline).baselineViolations).hasSize(1)
    }

    @Test
    fun `counts the errors per rule and file without the baseline`() {
        repository.write(path, "fun a() {\n    Thread.sleep(1)\n    Thread.sleep(2)\n}\n")
        repository.write(Baseline.DEFAULT_PATH, "fixed-sleep\t$path\t2\n")

        assertThat(
            Scanner(repository.root, Config.EMPTY).counts()
        ).containsExactly(entry(Baseline.Key("fixed-sleep", path), 2))
    }

    @Test
    fun `reads the baseline from the configured path`() {
        val config = Config(mapOf("tests" to mapOf("baseline" to ".claude/code-slop/baseline.tsv")))
        repository.write(".claude/code-slop/baseline.tsv", "fixed-sleep\t$path\t1\n")

        val result = scan("fun a() {\n    Thread.sleep(1)\n}\n", config)

        assertThat(result.errors).isEmpty()
        assertThat(result.tolerated.map { it.rule to it.line }).containsExactly("fixed-sleep" to 2)
    }

    @Test
    fun `fails on a test file that it cannot read`() {
        val result = Scanner(repository.root, Config.EMPTY).scan(listOf(path))

        assertThat(result.failures).hasSize(1)
        assertThat(result.failures.single()).startsWith(path)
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
        assertThat(full.notes).anyMatch { link in it && "symbolic link" in it }
        assertThat(named.errors).isEmpty()
        assertThat(named.failures).singleElement().asString().startsWith(deleted)
        assertThat(named.notes).anyMatch { link in it }
    }

    @Test
    fun `reports prose in an assertion as a candidate`() {
        val prose = "the cart holds three items and no more"
        val result = scan("fun a() {\n    assertThat(text()).isEqualTo(\"$prose\")\n}\n")

        assertThat(result.errors).isEmpty()
        assertThat(result.candidates.map { it.rule to it.line }).containsExactly("compares-incidental-prose" to 2)
    }

    @Test
    fun `gives the detectors the root, the configuration, and the test files of the scan`() {
        val config = Config(mapOf("tests" to mapOf("include" to listOf("checks/*.kt"))))
        val seen = mutableListOf<ScanContext>()
        val recorder =
            object : Detector {
                override val rule = "fixed-sleep"
                override val profile = Detector.ANY

                override fun detect(
                    file: SourceFile,
                    context: ScanContext
                ): List<Finding> {
                    seen += context
                    return listOf(Finding(1, "seen"))
                }
            }
        repository.write("checks/Rules.kt", "val a = 1\n")

        val result = Scanner(repository.root, config, detectors = listOf(recorder)).scan(listOf("checks/Rules.kt"))

        assertThat(
            result.errors.map { Triple(it.rule, it.line, it.message) }
        ).containsExactly(Triple("fixed-sleep", 1, "seen"))
        assertThat(seen.single().root).isEqualTo(repository.root)
        assertThat(seen.single().config).isSameAs(config)
        assertThat(seen.single().testFiles.isTest("checks/Rules.kt")).isTrue()
    }

    @Test
    fun `scans a test and its helper as the one source file that the scan holds for each path`() {
        val scanned = mutableMapOf<String, Pair<SourceFile, ScanContext>>()
        val recorder =
            object : Detector {
                override val rule = "always-passing-test"
                override val profile = Detector.ANY

                override fun detect(
                    file: SourceFile,
                    context: ScanContext
                ): List<Finding> {
                    scanned[file.path] = file to context
                    return emptyList()
                }
            }
        repository.write("tests/a.bats", "setup() {\n  load helper\n}\n@test \"x\" {\n  run true\n  check_ok\n}\n")
        repository.write("tests/helper.bash", $$"check_ok() {\n  [ \"$status\" -eq 0 ]\n}\n")

        Scanner(repository.root, Config.EMPTY, detectors = listOf(recorder)).scan(null)

        val (test, context) = scanned.getValue("tests/a.bats")
        assertThat(context.functions.loaders("tests/helper.bash", test.language).single()).isSameAs(test)
        assertThat(context.sources.of("tests/a.bats", test.language, "")).isSameAs(test)
        assertThat(scanned.getValue("tests/helper.bash").first)
            .isSameAs(context.sources.of("tests/helper.bash", test.language))
    }
}

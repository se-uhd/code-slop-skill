package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.support.isolatedGit
import de.seuhd.codeslop.cli.tests.Weakening
import de.seuhd.codeslop.cli.util.BuildVersion
import de.seuhd.codeslop.cli.vendor.Vendor
import de.seuhd.codeslop.cli.vendored.Copies
import de.seuhd.codeslop.cli.vendored.Manifest
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Files
import java.nio.file.Path

/**
 * `change-weakens-test` in diff mode: a change that removes assertions, adds a skip, lowers a threshold, or raises the
 * baseline.
 */
class WeakeningTest {
    @TempDir
    lateinit var work: Path

    private val repository by lazy { Repository(work.resolve("repo")) }
    private val test = "src/test/kotlin/CartTest.kt"
    private val checked =
        "import org.assertj.core.api.Assertions.assertThat\nimport org.junit.jupiter.api.Test\n\n" +
            "class CartTest {\n    @Test\n    fun total() {\n        assertThat(total()).isEqualTo(3)\n" +
            "        assertThat(count()).isEqualTo(1)\n    }\n}\n"

    private fun weakened(vararg paths: String) =
        Weakening(repository.root, Config.EMPTY, "HEAD").violations(paths.toList()).map { it.path }

    private fun ofOlderRelease(manifest: String): String {
        val parsed = Manifest.parse(MANIFEST, manifest) { true }
        return Manifest.render("2026-11", parsed.languages.orEmpty(), parsed.hashes)
    }

    @Test
    fun `a removed assertion and a new skip of a test fail, and an unchanged test passes`() {
        repository.write(test, checked)
        repository.commit()

        val unchanged = weakened(test)
        repository.write(test, checked.replace("        assertThat(count()).isEqualTo(1)\n", ""))
        val removed = weakened(test)
        repository.write(test, checked.replace("    @Test\n", "    @Disabled(\"slow on CI\")\n    @Test\n"))
        val skipped = weakened(test)

        assertThat(unchanged).isEmpty()
        assertThat(removed).containsExactly(test)
        assertThat(skipped).containsExactly(test)
    }

    @Test
    fun `a removed check of a Bats test and a fixme of a Playwright test fail by the syntax of their profiles`() {
        val bats = "test/order.bats"
        val spec = "tests/order.spec.ts"
        val checks =
            $$"@test \"order totals\" {\n    run total\n    [ \"$status\" -eq 0 ]\n    [ \"$output\" = 3 ]\n}\n"
        val page =
            "import { expect, test } from '@playwright/test'\n\ntest('order totals', async ({ page }) => {\n" +
                "  await expect(page.getByText('3')).toBeVisible()\n})\n"
        repository.write(bats, checks)
        repository.write(spec, page)
        repository.commit()

        repository.write(bats, checks.replace($$"    [ \"$output\" = 3 ]\n", ""))
        repository.write(spec, page.replace("test('order", "test.fixme('order"))
        val violations = Weakening(repository.root, Config.EMPTY, "HEAD").violations(listOf(bats, spec))

        assertThat(violations.map { it.path to it.message.substringBefore(' ') })
            .containsExactly(bats to "[change-weakens-test]", spec to "[change-weakens-test]")
    }

    @Test
    fun `blocks with the name of the file when the base of a changed test file is over the size limit of the scan`() {
        val checks = $$"@test \"x\" {\n    run true\n    [ \"$status\" -eq 0 ]\n    [ -z \"$output\" ]\n}\n"
        repository.write(BATS, checks + "#" + "x".repeat(LIMIT))
        repository.commit()
        repository.write(BATS, checks.replace($$"    [ -z \"$output\" ]\n", ""))

        val result = weakened(repository.root, Config.EMPTY, "HEAD", listOf(BATS))

        assertThat(result.exitCode).isEqualTo(CheckResult.EXIT_VIOLATIONS)
        assertThat(result.violations.map { it.path }).containsExactly(BATS)
    }

    @Test
    fun `blocks with the name of the file when a changed test or build file is over the limit in the working tree`() {
        val checks = $$"@test \"x\" {\n    run true\n    [ \"$status\" -eq 0 ]\n    [ -z \"$output\" ]\n}\n"
        val build = "gradle.properties"
        repository.write(BATS, checks)
        repository.write(build, "mutationThreshold=90\n")
        repository.commit()
        repository.write(BATS, checks.replace($$"    [ -z \"$output\" ]\n", "") + "#" + "x".repeat(LIMIT))
        repository.write(build, "mutationThreshold=80\n#" + "x".repeat(LIMIT))

        val results = listOf(BATS, build).map { weakened(repository.root, Config.EMPTY, "HEAD", listOf(it)) }

        assertThat(results.map { it.exitCode }).containsOnly(CheckResult.EXIT_VIOLATIONS)
        assertThat(results.flatMap { result -> result.violations.map { it.path } }).containsExactly(BATS, build)
    }

    @Test
    fun `reads only the blobs of the checked files in a blobless clone with a sparse checkout`() {
        val checks = $$"@test \"x\" {\n    run true\n    [ \"$status\" -eq 0 ]\n    [ -z \"$output\" ]\n}\n"
        repository.write(BATS, checks)
        repeat(OTHER_FILES) { repository.write("lib/f$it.txt", "file $it\n") }
        repository.commit()
        repository.git("config", "uploadpack.allowFilter", "true")
        repository.git("config", "uploadpack.allowAnySHA1InWant", "true")
        val clone = work.resolve("clone")
        val url = "file://${repository.root}"
        git(work, "clone", "-q", "--filter=blob:none", "--sparse", url, clone.toString())
        git(clone, "sparse-checkout", "set", BATS.substringBefore('/'))
        Files.writeString(clone.resolve(BATS), checks.replace($$"    [ -z \"$output\" ]\n", ""))

        val result = weakened(clone, Config.EMPTY, "HEAD", listOf(BATS))
        val listed = git(clone, "rev-list", "--objects", "--missing=print", "HEAD")
        val missing = listed.lines().count { it.startsWith("?") }

        assertThat(result.violations.map { it.path }).containsExactly(BATS)
        assertThat(missing).isEqualTo(OTHER_FILES)
    }

    private fun git(
        dir: Path,
        vararg args: String
    ): String {
        val process = isolatedGit(dir, args.toList()).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText()
        check(process.waitFor() == 0) { "git ${args.toList()}: $output" }
        return output
    }

    @Test
    fun `counts a call of a helper of a loaded file as the assertions of its body, as in seuhd-infra at 073d0e8`() {
        val bats = "tests/mac-check.bats"
        val helper =
            $$"""
            output_has() {
                local text
                text=$(say "$@") || return 1
                [[ $output == *"$text"* ]] || return 1
            }
            in_test_container() {
                [[ ${SEUHD_INFRA_CONTAINER_TEST:-} == 1 && -f /.dockerenv ]]
            }
            """.trimIndent()
        val inline =
            $$"""
            in_container() {
                [[ ${SEUHD_INFRA_CONTAINER_TEST:-} == 1 && -f /.dockerenv ]]
            }
            @test "reports the updates" {
                in_container || skip "outside a container"
                run mac/check.sh
                [[ $output == *"$(say updates 2)"* ]]
                [[ $output == *"$(say outdated brew)"* ]]
            }
            """.trimIndent()
        val helpers =
            """
            setup() {
                load helper
            }
            @test "reports the updates" {
                in_test_container || skip "outside a container"
                run mac/check.sh
                output_has updates 2
                output_has outdated brew
            }
            """.trimIndent()
        repository.write("tests/helper.bash", helper)
        repository.write(bats, inline)
        repository.commit()

        repository.write(bats, helpers)
        val switched = weakened(bats)
        repository.commit()
        repository.write(bats, helpers.replace("    output_has outdated brew\n", ""))
        val dropped = weakened(bats)

        assertThat(switched).isEmpty()
        assertThat(dropped).containsExactly(bats)
    }

    @Test
    fun `reads a loaded helper at the base, so weakening it in a change that also edits the test fails`() {
        val calls = "setup() {\n    load helper\n}\n@test \"x\" {\n    run true\n    check_ok\n}\n"
        repository.write("tests/helper.bash", LINKED_CHECKS)
        repository.write("tests/a.bats", calls)
        repository.commit()

        repository.write("tests/helper.bash", LINKED_CHECKS.replace($$"    [ -n \"$output\" ]\n", ""))
        repository.write("tests/a.bats", calls.replace("@test \"x\"", "@test \"runs\""))

        assertThat(weakened("tests/a.bats", "tests/helper.bash")).containsExactly("tests/a.bats")
    }

    @Test
    fun `does not count the functions of a helper behind a link in either state`() {
        repository.write("lib/checks.sh", LINKED_CHECKS)
        repository.write(LINKED_TEST, LINKED_CALLS)
        Files.createSymbolicLink(repository.root.resolve("tests/helper.bash"), Path.of("../lib/checks.sh"))
        repository.commit()

        repository.write(LINKED_TEST, LINKED_CALLS.replace("    check_ok\n", ""))

        assertThat(weakened(LINKED_TEST)).isEmpty()
    }

    @Test
    fun `counts the functions of a helper with a line feed in its name in both states`() {
        val calls = LINKED_CALLS.replace("load helper", $$"source \"$BATS_TEST_DIRNAME/lib/$HELPER\"")
        repository.write("tests/lib/a\nb.bash", LINKED_CHECKS)
        repository.write(LINKED_TEST, calls)
        repository.commit()

        repository.write(LINKED_TEST, calls.replace(STATUS, ""))

        assertThat(weakened(LINKED_TEST)).containsExactly(LINKED_TEST)
    }

    @Test
    fun `does not read a test file behind a link in either state`() {
        val calls = $$"@test \"x\" {\n    run true\n    [ \"$status\" -eq 0 ]\n    [ -n \"$output\" ]\n}\n"
        repository.write("suites/full.bats", calls)
        repository.write("suites/empty.bats", "@test \"x\" {\n    run true\n}\n")
        Files.createDirectories(repository.root.resolve("tests"))
        val link = repository.root.resolve("tests/main.bats")
        Files.createSymbolicLink(link, Path.of("../suites/full.bats"))
        repository.commit()

        Files.delete(link)
        Files.createSymbolicLink(link, Path.of("../suites/empty.bats"))

        assertThat(weakened("tests/main.bats")).isEmpty()
    }

    @ParameterizedTest
    @ValueSource(booleans = [true, false])
    fun `counts the functions of a loaded file up to the size limit in both states, and none of a larger one`(
        removed: Boolean
    ) {
        val sized = { name: String, size: Int -> "$name() {\n$STATUS}\n#".let { it + "x".repeat(size - it.length) } }
        repository.write("tests/helper.bash", sized("check_ok", LIMIT))
        repository.write("tests/large.bash", sized("check_large", LIMIT + 1))
        repository.write(LINKED_TEST, SIZED_CALLS)
        repository.commit()

        repository.write(LINKED_TEST, if (removed) SIZED_CALLS.replace(STATUS, "") else "# checked\n$SIZED_CALLS")

        assertThat(weakened(LINKED_TEST)).isEqualTo(if (removed) listOf(LINKED_TEST) else emptyList())
    }

    @Test
    fun `does not count a function of a copy of vendor, so a test that stops calling one does not lose a check`() {
        Vendor(repository.root, Config.EMPTY, version = BuildVersion.CURRENT).write()
        repository.write(HOOK_TEST, HOOK_CALLS)
        repository.commit()

        repository.write(HOOK_TEST, HOOK_CALLS.replace(CALL, ""))

        assertThat(weakened(HOOK_TEST)).isEmpty()
    }

    @Test
    fun `does not count a function of the copy of an older release that the change replaces by the copy of this one`() {
        Vendor(repository.root, Config.EMPTY, version = BuildVersion.CURRENT).write()
        val text = Files.readString(repository.root.resolve(HOOK))
        val current = Files.readString(repository.root.resolve(MANIFEST))
        repository.write(HOOK, "$text# older\n")
        val older = current.replace(Copies.sha256(text), Copies.sha256("$text# older\n"))
        repository.write(MANIFEST, ofOlderRelease(older))
        repository.write(HOOK_TEST, HOOK_CALLS)
        repository.commit()

        repository.write(HOOK, text)
        repository.write(MANIFEST, current)
        repository.write(HOOK_TEST, "# The hooks of code-slop.\n$HOOK_CALLS")

        assertThat(weakened(HOOK_TEST)).isEmpty()
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex", "pi"])
    fun `the hooks take a call of a loaded helper as an assertion and as a read of the output`(client: String) {
        val bats = "tests/greet.bats"
        val helper = $$"output_has() {\n    [[ $output == *\"$1\"* ]] || return 1\n}\n"
        val inline = $$"@test \"greets\" {\n    run greet\n    [[ $output == *hello* ]]\n}\n"
        val helpers = "setup() {\n    load helper\n}\n@test \"greets\" {\n    run greet\n    output_has hello\n}\n"
        repository.write("tests/helper.bash", helper)
        repository.write(bats, inline)
        repository.commit()
        val dispatcher = Dispatcher(repository.root)
        dispatcher.handle(Events.parse(client, "user-prompt-submit", repository.root))

        repository.write(bats, helpers)
        val edit = dispatcher.handle(Events.edit(client, repository.root, bats))
        val stop = dispatcher.handle(Events.parse(client, "stop", repository.root))
        repository.write(bats, helpers.replace("    output_has hello\n", ""))
        dispatcher.handle(Events.edit(client, repository.root, bats))
        val dropped = dispatcher.handle(Events.parse(client, "stop", repository.root))

        assertThat(edit.exitCode).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(stop.stdout).doesNotContain("\"block\"")
        assertThat(dropped.stdout).contains("\"block\"", "[change-weakens-test]", "[always-passing-test]")
    }

    @Test
    fun `counts a call of a helper named like an assertion as the assertions of its body, as in campus at 62a321d7`() {
        val spec = "frontend/e2e/a11y.spec.ts"
        val head = "import { expect, test } from '@playwright/test'\nimport { describe } from 'vitest'\n\n"
        val helper =
            "async function expectNoViolations(page: Page): Promise<void> {\n" +
                "  expect(await scan(page)).toEqual([])\n}\n\n"
        val park = "  await page.mouse.move(0, 0)\n  await expect(page.locator('.tooltip')).toHaveCount(0)\n"
        val tests =
            "test('landing', async ({ page }) => {\n  await expectNoViolations(page)\n})\n" +
                "test('form', async ({ page }) => {\n$park  await expectNoViolations(page)\n})\n"
        repository.write(spec, head + helper + tests)
        repository.commit()

        repository.write(spec, head + helper.replace("{\n", "{\n$park") + tests.replace(park, ""))

        assertThat(weakened(spec)).isEmpty()
    }

    @Test
    fun `counts a call of a function of the test file as the assertions of its body`() {
        val checks = "        assertThat(cart.total()).isEqualTo(3)\n        assertThat(cart.count()).isEqualTo(1)\n"
        val helper =
            checked.replace(
                "        assertThat(total()).isEqualTo(3)\n        assertThat(count()).isEqualTo(1)\n",
                "        checkCart(Cart())\n"
            ) + "\nprivate fun checkCart(cart: Cart) {\n$checks}\n"
        repository.write(test, checked)
        repository.commit()

        repository.write(test, helper)

        assertThat(weakened(test)).isEmpty()
    }

    @Test
    fun `counts a command of bats that fails the test as a check, and not one in a pipe or a substitution`() {
        val bats = "tests/mac-check.bats"
        val lines =
            listOf(
                $$"    run -1 grep -q '^notify' \"$CALLS\"\n",
                $$"    run ! grep -q '^update_to' \"$CALLS\"\n",
                $$"    grep -q 'studio-1' \"$CALLS\"\n",
                $$"    cmp \"$OUT\" expected.json\n",
                $$"    diff -u expected.txt \"$OUT\"\n",
                $$"    grep -q 'studio-2' \"$CALLS\" || true\n"
            )
        val none = $$"    grep -c notify \"$CALLS\" | sort\n    count=$(grep -c notify \"$CALLS\")\n"
        val check = "@test \"mac-check reports\" {\n    run check_macs\n${lines.joinToString("")}$none}\n"
        repository.write(bats, check)
        repository.commit()

        val weakened =
            lines.map { line ->
                repository.write(bats, check.replace(line, ""))
                weakened(bats).isNotEmpty()
            }
        repository.write(bats, check.replace(none, ""))
        val unchecked = weakened(bats)

        assertThat(weakened).containsExactly(true, true, true, true, true, false)
        assertThat(unchecked).isEmpty()
    }

    @Test
    fun `counts the command skip of bats as a skip, and not a variable of that name`() {
        val bats = "tests/notify.bats"
        val check = $$"@test \"notifies\" {\n    run notify\n    [ \"$status\" -eq 0 ]\n}\n"
        repository.write(bats, check)
        repository.commit()

        val assignment = $$"    skip=$(say skipped)\n    run notify \"$skip\"\n"
        repository.write(bats, check.replace("    run notify\n", assignment))
        val variable = weakened(bats)
        repository.write(bats, check.replace("    run notify\n", "    skip \"no network\"\n    run notify\n"))
        val skipped = weakened(bats)

        assertThat(variable).isEmpty()
        assertThat(skipped).containsExactly(bats)
    }

    @Test
    fun `counts by the profiles of either version, and an unchanged skip and a file of no tool pass`() {
        val dropped = "tests/a.spec.ts"
        val added = "tests/b.spec.ts"
        val skipped = "tests/c.spec.ts"
        val import = "import { expect, test } from '@playwright/test'\n"
        repository.write(dropped, "${import}test('a', async () => {\n  expect(1).toBe(1)\n})\n")
        repository.write(added, "test('b', async () => {})\n")
        repository.write(skipped, "${import}test.skip('c', async () => {})\n")
        repository.write("docs/notes.md", "coverage = 90\n")
        repository.commit()

        repository.write(dropped, "test('a', async () => {})\n")
        repository.write(added, "${import}test.fixme('b', async () => {})\n")
        repository.write(skipped, "${import}test.skip('c', async () => {})\n// the same skip\n")
        repository.write("docs/notes.md", "coverage = 80\n")
        val violations = weakened(dropped, added, skipped, "docs/notes.md")

        assertThat(violations).containsExactly(dropped, added)
    }

    @Test
    fun `counts by the profile of the new version, when a change adds its import and removes the assertion`() {
        val spec = "tests/d.spec.ts"
        repository.write(spec, "test('d', async () => {\n  expect(page).toHaveTitle('Cart')\n})\n")
        repository.commit()

        repository.write(spec, "import { test } from '@playwright/test'\ntest('d', async () => {})\n")

        assertThat(weakened(spec)).containsExactly(spec)
    }

    @Test
    fun `does not count the syntax of a framework that applies to neither version`() {
        val spec = "tests/e.spec.ts"
        val import = "import { test } from '@playwright/test'\n"
        repository.write(spec, "${import}test('e', async () => {})\n")
        repository.commit()

        repository.write(spec, "${import}test('e', async () => {})\nconst it = { skip: () => {} }\nit.skip()\n")

        assertThat(weakened(spec)).isEmpty()
    }

    @Test
    fun `a lower threshold of a build file fails, and a higher one and an unchanged one pass`() {
        repository.write("gradle.properties", "coverageLines=0.90\nmutationThreshold=90\ntestStrengthThreshold=90\n")
        repository.commit()

        repository.write("gradle.properties", "coverageLines=0.95\nmutationThreshold=85\ntestStrengthThreshold=90\n")

        assertThat(Weakening(repository.root, Config.EMPTY, "HEAD").violations(listOf("gradle.properties")))
            .singleElement()
            .satisfies({ assertThat(it.message).contains("mutationThreshold from 90.0 to 85.0") })
    }

    @Test
    fun `names a threshold that a build file sets twice by its occurrence`() {
        val rules = "    rule { minimum = \"0.80\".toBigDecimal() }\n    rule { minimum = \"0.70\".toBigDecimal() }\n"
        repository.write("build.gradle.kts", "violationRules {\n$rules}\n")
        repository.commit()

        repository.write("build.gradle.kts", "violationRules {\n${rules.replace("0.70", "0.60")}}\n")

        assertThat(Weakening(repository.root, Config.EMPTY, "HEAD").violations(listOf("build.gradle.kts")))
            .singleElement()
            .satisfies({ assertThat(it.message).contains("minimum (2) from 0.7 to 0.6") })
    }

    @Test
    fun `the Stop hook blocks a raised baseline, also when the shell edited it`() {
        repository.write(test, checked)
        repository.write("code-slop-baseline.tsv", "# baseline\nfixed-sleep\t$test\t1\n")
        repository.commit()
        repository.write("code-slop-baseline.tsv", "# baseline\nfixed-sleep\t$test\t2\nalways-passing-test\t$test\t1\n")

        val output = Dispatcher(repository.root).handle(Events.parse("claude", "stop", repository.root))

        assertThat(output.exitCode).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(output.stdout)
            .contains("\"block\"")
            .contains("[change-weakens-test]")
            .contains("fixed-sleep")
            .contains("always-passing-test")
    }

    @Test
    fun `an edit of the baseline that raises a count fails right away`() {
        repository.write("code-slop-baseline.tsv", "# baseline\nfixed-sleep\t$test\t1\n")
        repository.commit()
        repository.write("code-slop-baseline.tsv", "# baseline\nfixed-sleep\t$test\t3\n")

        val output =
            Dispatcher(
                repository.root
            ).handle(Events.edit("claude", repository.root, "code-slop-baseline.tsv"))

        assertThat(output.exitCode).isEqualTo(CheckResult.EXIT_VIOLATIONS)
        assertThat(output.stderr).contains("[change-weakens-test]")
    }

    @Test
    fun `counts a removed assertion next to a copy of an older release`() {
        Vendor(repository.root, Config.EMPTY, version = BuildVersion.CURRENT).write()
        val text = Files.readString(repository.root.resolve(HOOK))
        val current = Files.readString(repository.root.resolve(MANIFEST))
        repository.write(HOOK, "$text# older\n")
        val older = current.replace(Copies.sha256(text), Copies.sha256("$text# older\n"))
        repository.write(MANIFEST, ofOlderRelease(older))
        repository.write(HOOK_TEST, HOOK_CALLS)
        repository.commit()

        repository.write(HOOK_TEST, HOOK_CALLS.replace(STATUS, ""))

        assertThat(weakened(HOOK_TEST)).containsExactly(HOOK_TEST)
    }

    @Test
    fun `does not count the assertions that a change moves into a copy of vendor`() {
        Vendor(repository.root, Config.EMPTY, version = BuildVersion.CURRENT).write()
        val text = Files.readString(repository.root.resolve(HOOK))
        repository.write(HOOK_TEST, HOOK_CALLS)
        repository.commit()

        val moved = $$"$$text\nchecked_run() {\n    run true\n    [ \"$status\" -eq 0 ]\n}\n"
        repository.write(HOOK, moved)
        repository.write(HOOK_TEST, HOOK_CALLS.replace("    run true\n$STATUS", "    checked_run\n"))

        assertThat(weakened(HOOK_TEST)).containsExactly(HOOK_TEST)
    }

    private companion object {
        const val HOOK = ".claude/hooks/code-slop-hook.sh"
        const val MANIFEST = ".claude/code-slop/vendor.tsv"
        const val HOOK_TEST = "tests/hooks.bats"
        const val CALL = "    committed a b\n"
        const val STATUS = $$"    [ \"$status\" -eq 0 ]\n"
        const val HOOK_CALLS =
            $$"load_hook() {\n    source \"$REPO_DIR/.claude/hooks/$1\"\n}\n@test \"x\" {\n" +
                $$"    load_hook code-slop-hook.sh\n    run true\n    [ \"$status\" -eq 0 ]\n" + CALL + "}\n"
        const val LIMIT = 2_000_000
        const val BATS = "tests/size.bats"
        const val OTHER_FILES = 30
        const val SIZED_CALLS =
            "setup() {\n    load helper\n    load large\n}\n@test \"x\" {\n    run true\n" + STATUS +
                "    check_ok\n    check_large\n}\n"
        const val LINKED_TEST = "tests/linked.bats"
        const val LINKED_CHECKS = $$"check_ok() {\n    [ \"$status\" -eq 0 ]\n    [ -n \"$output\" ]\n}\n"
        const val LINKED_CALLS =
            "setup() {\n    load helper\n}\n@test \"x\" {\n    run true\n$STATUS    check_ok\n}\n"
    }
}

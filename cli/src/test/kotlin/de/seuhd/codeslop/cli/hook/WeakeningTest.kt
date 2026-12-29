package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.support.InstallLayout
import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.support.finish
import de.seuhd.codeslop.cli.support.isolatedGit
import de.seuhd.codeslop.cli.support.words
import de.seuhd.codeslop.cli.tests.Weakening
import de.seuhd.codeslop.cli.util.BuildVersion
import de.seuhd.codeslop.cli.util.GitTree
import de.seuhd.codeslop.cli.vendored.VendoredCopy
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Files
import java.nio.file.Path

/**
 * `workaround` in diff mode: a change that removes assertions, adds a skip, lowers a threshold, or raises the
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
        Weakening(repository.root, InstallLayout.config(), GitTree(repository.root, "HEAD"))
            .issues(paths.toList())
            .map { it.path }

    @Test
    fun `a removed assertion and a new skip of a test fail, and an unchanged test passes`() {
        repository.write(test, checked)
        repository.commit()

        val unchanged = weakened(test)
        repository.write(test, checked.replace("        assertThat(count()).isEqualTo(1)\n", ""))
        val removed = weakened(test)
        repository.write(test, checked.replace("    @Test\n", "    @Disabled\n    @Test\n"))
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
        val issues =
            Weakening(repository.root, InstallLayout.config(), GitTree(repository.root, "HEAD"))
                .issues(listOf(bats, spec))

        assertThat(issues.map { it.path to it.kind })
            .containsExactly(bats to "fewer-assertions", spec to "more-skipped-tests")
    }

    @Test
    fun `blocks with the name of the file when Git does not return the base of a changed test file`() {
        val checks = $$"@test \"x\" {\n    run true\n    [ \"$status\" -eq 0 ]\n    [ -z \"$output\" ]\n}\n"
        repository.write(BATS, checks)
        repository.commit()
        repository.git("update-index", "--cacheinfo", "100644,${"1".repeat(HASH)},$BATS")
        val written = repository.git("write-tree", "--missing-ok")
        repository.git("update-ref", "HEAD", repository.git("commit-tree", written, "-p", "HEAD", "-m", "test: lose"))
        repository.write(BATS, checks.replace($$"    [ -z \"$output\" ]\n", ""))

        val result =
            weakening(repository.root, InstallLayout.config(), GitTree(repository.root, "HEAD"), listOf(BATS))
                .blocking()

        assertThat(result.exitCode).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(result.issues.map { it.path to it.kind }).containsExactly(BATS to "failed-comparison")
    }

    @Test
    fun `compares a changed test or build file over two million bytes as any other file`() {
        val checks = $$"@test \"x\" {\n    run true\n    [ \"$status\" -eq 0 ]\n    [ -z \"$output\" ]\n}\n"
        val build = "gradle.properties"
        repository.write(BATS, checks + PADDING)
        repository.write(build, "mutationThreshold=90\n$PADDING")
        repository.commit()
        repository.write(BATS, checks.replace($$"    [ -z \"$output\" ]\n", "") + PADDING)
        repository.write(build, "mutationThreshold=80\n$PADDING")

        val results =
            listOf(BATS, build).map {
                weakening(repository.root, InstallLayout.config(), GitTree(repository.root, "HEAD"), listOf(it))
            }

        assertThat(results.flatMap { it.failures }).isEmpty()
        assertThat(results.flatMap { result -> result.issues.map { it.path } }).containsExactly(BATS, build)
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

        val result = weakening(clone, InstallLayout.config(), GitTree(clone, "HEAD"), listOf(BATS)).blocking()
        val listed = git(clone, "rev-list", "--objects", "--missing=print", "HEAD")
        val missing = listed.lines().count { it.startsWith("?") }

        assertThat(result.issues.map { it.path }).containsExactly(BATS)
        assertThat(missing).isEqualTo(OTHER_FILES)
    }

    private fun git(
        dir: Path,
        vararg args: String
    ): String {
        val ended = isolatedGit(dir, args.toList()).redirectErrorStream(true).finish(TIMEOUT)
        check(ended.code == 0) { "git ${args.toList()}: ${ended.output}" }
        return ended.output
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

        repository.write(LINKED_TEST, LINKED_CALLS.replace(LINKED_CALL, ""))
        val withoutCall = weakened(LINKED_TEST)
        repository.write(LINKED_TEST, LINKED_CALLS.replace(STATUS, ""))
        val withoutAssertion = weakened(LINKED_TEST)

        assertThat(withoutCall).isEmpty()
        assertThat(withoutAssertion).containsExactly(LINKED_TEST)
    }

    @Test
    fun `counts the functions of a helper with a line feed in its name in both states`() {
        val calls = LINKED_CALLS.replace("load helper", $$"source \"$BATS_TEST_DIRNAME/lib/$HELPER\"")
        repository.write("tests/lib/a\nb.bash", LINKED_CHECKS)
        repository.write(LINKED_TEST, calls)
        repository.commit()

        repository.write(LINKED_TEST, "# checked\n$calls")
        val withCall = weakened(LINKED_TEST)
        repository.write(LINKED_TEST, calls.replace(LINKED_CALL, ""))
        val withoutCall = weakened(LINKED_TEST)

        assertThat(withCall).isEmpty()
        assertThat(withoutCall).containsExactly(LINKED_TEST)
    }

    @Test
    fun `does not read a test file behind a link in either state`() {
        val calls = $$"@test \"x\" {\n    run true\n    [ \"$status\" -eq 0 ]\n    [ -n \"$output\" ]\n}\n"
        repository.write("suites/full.bats", calls)
        repository.write("suites/empty.bats", "@test \"x\" {\n    run true\n}\n")
        repository.write("tests/file.bats", calls)
        Files.createSymbolicLink(repository.root.resolve("tests/link.bats"), Path.of("../suites/full.bats"))
        repository.commit()

        val tests = listOf("tests/file.bats", "tests/link.bats")
        tests.map(repository.root::resolve).forEach {
            Files.delete(it)
            Files.createSymbolicLink(it, Path.of("../suites/empty.bats"))
        }

        val linked = weakened(*tests.toTypedArray())
        Files.delete(repository.root.resolve("tests/link.bats"))
        repository.write("tests/link.bats", calls)
        Files.delete(repository.root.resolve("suites/full.bats"))

        assertThat(linked).isEmpty()
        assertThat(weakened("tests/link.bats", "suites/full.bats")).containsExactly("suites/full.bats")
    }

    @ParameterizedTest
    @ValueSource(booleans = [true, false])
    fun `counts the functions of a loaded file over two million bytes in both states`(removed: Boolean) {
        val sized = { name: String -> "$name() {\n$STATUS}\n$PADDING" }
        repository.write("tests/helper.bash", sized("check_ok"))
        repository.write("tests/large.bash", sized("check_large"))
        repository.write(LINKED_TEST, SIZED_CALLS)
        repository.commit()

        val changed = if (removed) SIZED_CALLS.replace("    check_large\n", "") else "# checked\n$SIZED_CALLS"
        repository.write(LINKED_TEST, changed)

        assertThat(weakened(LINKED_TEST)).isEqualTo(if (removed) listOf(LINKED_TEST) else emptyList())
    }

    @Test
    fun `does not count a function of a copy of install, so a test that stops calling one does not lose a check`() {
        VendoredCopy(repository.root, InstallLayout.config(), version = BuildVersion.CURRENT).write()
        val text = Files.readString(repository.root.resolve(HOOK))
        repository.write(HOOK, "$text\n$CHECKED_RUN")
        repository.write(HOOK_TEST, HOOK_CALLS)
        repository.commit()

        repository.write(HOOK_TEST, HOOK_CALLS.replace(CALL, ""))

        assertThat(weakened(HOOK_TEST)).isEmpty()
    }

    @Test
    fun `does not count a function of the copy of an older release that the change replaces by the copy of this one`() {
        VendoredCopy(repository.root, InstallLayout.config(), version = BuildVersion.CURRENT).write()
        val text = Files.readString(repository.root.resolve(HOOK))
        repository.write(HOOK, "$text\n$CHECKED_RUN")
        repository.write(HOOK_TEST, HOOK_CALLS)
        repository.commit()

        repository.write(HOOK, text)
        repository.write(HOOK_TEST, "# The hooks of code-slop.\n$HOOK_CALLS")

        assertThat(weakened(HOOK_TEST)).isEmpty()
    }

    @Test
    fun `the commands take a call of a loaded helper as an assertion and as a read of the output`() {
        val bats = "tests/greet.bats"
        val helper = $$"output_has() {\n    [[ $output == *\"$1\"* ]] || return 1\n}\n"
        val inline = $$"@test \"greets\" {\n    run greet\n    [[ $output == *hello* ]]\n}\n"
        val helpers = "setup() {\n    load helper\n}\n@test \"greets\" {\n    run greet\n    output_has hello\n}\n"
        repository.write("tests/helper.bash", helper)
        repository.write(bats, inline)
        repository.commit()

        repository.write(bats, helpers)
        val edit = FileChecks(repository.root).check(listOf(repository.root.resolve(bats)), null)
        val stop = TurnEnd(listOf(repository.root)).check(null)
        repository.write(bats, helpers.replace("    output_has hello\n", ""))
        val dropped = TurnEnd(listOf(repository.root)).check(null)

        assertThat(edit.exitCode).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(stop.blocks).isFalse()
        assertThat(dropped.blocks).isTrue()
        assertThat(
            dropped.worktrees.values
                .single()
                .issues
                .joinToString()
        ).contains("$bats: [fewer-assertions]")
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
        repository.write(bats, check.replace("    run notify\n", "    skip\n    run notify\n"))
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
        val issues = weakened(dropped, added, skipped, "docs/notes.md")

        assertThat(issues).containsExactly(dropped, added)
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

        assertThat(
            Weakening(repository.root, InstallLayout.config(), GitTree(repository.root, "HEAD"))
                .issues(listOf("gradle.properties"))
        ).singleElement()
            .satisfies({
                assertThat(it.path to it.kind).isEqualTo("gradle.properties" to "lowered-threshold")
                assertThat(it.message.words()).containsSubsequence("mutationThreshold", "90.0", "85.0")
            })
    }

    @Test
    fun `names a threshold that a build file sets twice by its occurrence`() {
        val rules = "    rule { minimum = \"0.80\".toBigDecimal() }\n    rule { minimum = \"0.70\".toBigDecimal() }\n"
        repository.write("build.gradle.kts", "violationRules {\n$rules}\n")
        repository.commit()

        repository.write("build.gradle.kts", "violationRules {\n${rules.replace("0.70", "0.60")}}\n")

        assertThat(
            Weakening(repository.root, InstallLayout.config(), GitTree(repository.root, "HEAD"))
                .issues(listOf("build.gradle.kts"))
        ).singleElement()
            .satisfies({
                assertThat(it.path to it.kind).isEqualTo("build.gradle.kts" to "lowered-threshold")
                assertThat(it.message.words()).containsSubsequence("violationRules.rule.minimum", "(2)", "0.7", "0.6")
            })
    }

    @Test
    fun `check-changed-files blocks a raised baseline, also when the shell edited it`() {
        repository.write(test, checked)
        repository.write("code-slop-baseline.csv", "rule,file,count\nfixed-wait,$test,1\n")
        repository.commit()
        repository.write(
            "code-slop-baseline.csv",
            "rule,file,count\nfixed-wait,$test,2\nneverfail-test,$test,1\n"
        )

        val output = TurnEnd(listOf(repository.root)).check(null)

        assertThat(output.blocks).isTrue()
        assertThat(
            output.worktrees.values
                .single()
                .issues
                .joinToString()
        ).contains("code-slop-baseline.csv: [raised-baseline-count]")
            .contains("fixed-wait")
            .contains("neverfail-test")
    }

    @Test
    fun `an edit of the baseline that raises a count fails right away`() {
        repository.write("code-slop-baseline.csv", "rule,file,count\nfixed-wait,$test,1\n")
        repository.commit()
        repository.write("code-slop-baseline.csv", "rule,file,count\nfixed-wait,$test,3\n")

        val output = FileChecks(repository.root).check(listOf(repository.root.resolve("code-slop-baseline.csv")), null)

        assertThat(output.exitCode).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(output.issues.map { it.path to it.kind })
            .containsExactly("code-slop-baseline.csv" to "raised-baseline-count")
    }

    @Test
    fun `counts a removed assertion next to a copy of an older release`() {
        VendoredCopy(repository.root, InstallLayout.config(), version = BuildVersion.CURRENT).write()
        val text = Files.readString(repository.root.resolve(HOOK))
        repository.write(HOOK, "$text# older\n")
        repository.write(HOOK_TEST, HOOK_CALLS)
        repository.commit()

        repository.write(HOOK_TEST, HOOK_CALLS.replace(STATUS, ""))

        assertThat(weakened(HOOK_TEST)).containsExactly(HOOK_TEST)
    }

    @Test
    fun `does not count the assertions that a change moves into a copy of install`() {
        VendoredCopy(repository.root, InstallLayout.config(), version = BuildVersion.CURRENT).write()
        val text = Files.readString(repository.root.resolve(HOOK))
        repository.write(HOOK_TEST, HOOK_CALLS)
        repository.commit()

        repository.write(HOOK, "$text\n$CHECKED_RUN")
        repository.write(HOOK_TEST, HOOK_CALLS.replace("    run true\n$STATUS", CALL))

        assertThat(weakened(HOOK_TEST)).containsExactly(HOOK_TEST)
    }

    @Test
    fun `counts the assertion behind a helper whose body is only the call of another helper`() {
        val helpers =
            "import org.junit.jupiter.api.Assertions.assertEquals\nimport org.junit.jupiter.api.Test\n\n" +
                "class CartTest {\n    @Test\n    fun total() {\n        a()\n    }\n\n    private fun a() = b()\n\n" +
                "    private fun b() {\n        assertEquals(1, count())\n    }\n}\n"
        repository.write(test, helpers)
        repository.commit()

        repository.write(test, helpers.replace("assertEquals(1, count())", "println(count())"))

        assertThat(weakened(test)).containsExactly(test)
    }

    @Test
    fun `does not count the assertions of a copy of install in the base either`() {
        VendoredCopy(repository.root, InstallLayout.config(), version = BuildVersion.CURRENT).write()
        val text = Files.readString(repository.root.resolve(HOOK))
        repository.write(HOOK, "$text\n$CHECKED_RUN")
        repository.write(HOOK_TEST, HOOK_CALLS.replace("    run true\n$STATUS", CALL))
        repository.commit()

        assertThat(weakened(HOOK_TEST)).isEmpty()
    }

    private companion object {
        const val TIMEOUT = 60L
        const val HOOK = InstallLayout.WRAPPER_SCRIPT
        const val HOOK_TEST = "tests/hooks.bats"
        const val CALL = "    checked_run\n"
        const val STATUS = $$"    [ \"$status\" -eq 0 ]\n"
        const val CHECKED_RUN = "checked_run() {\n    run true\n$STATUS}\n"
        const val HOOK_CALLS =
            $$"load_hook() {\n    source \"$REPO_DIR/.claude/code-slop/hooks/$1\"\n}\n@test \"x\" {\n" +
                $$"    load_hook run-code-slop.sh\n    run true\n    [ \"$status\" -eq 0 ]\n" + CALL + "}\n"
        val PADDING = "# ${"padding ".repeat(12)}\n".repeat(20_202)
        const val HASH = 40
        const val BATS = "tests/size.bats"
        const val OTHER_FILES = 30
        const val SIZED_CALLS =
            "setup() {\n    load helper\n    load large\n}\n@test \"x\" {\n    run true\n" + STATUS +
                "    check_ok\n    check_large\n}\n"
        const val LINKED_TEST = "tests/linked.bats"
        const val LINKED_CHECKS = $$"check_ok() {\n    [ \"$status\" -eq 0 ]\n    [ -n \"$output\" ]\n}\n"
        const val LINKED_CALL = "    check_ok\n"
        const val LINKED_CALLS = "setup() {\n    load helper\n}\n@test \"x\" {\n    run true\n$STATUS$LINKED_CALL}\n"
    }
}

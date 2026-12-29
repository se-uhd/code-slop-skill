package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.tests.Scanner
import de.seuhd.codeslop.cli.tests.Weakening
import de.seuhd.codeslop.cli.util.GitTree
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource
import java.nio.file.Path

/**
 * `workaround` and `scan-tests` read the reason of a skip with the same detectors: a skip with a reason that the scan
 * accepts is no finding of either, and a skip that the scan reports is one of both. A skip without a reason that no
 * detector reports, such as an assumption about the machine, is a finding of the comparison alone.
 */
class SkipReasonsTest {
    @TempDir
    lateinit var work: Path

    @ParameterizedTest
    @MethodSource("skips")
    fun `counts a new skip in a change unless the scan accepts its reason`(
        path: String,
        text: String,
        skip: String,
        found: Found
    ) {
        val repository = Repository(work.resolve("repo"))
        repository.write(path, text.replace(PLACE, ""))
        repository.commit()
        repository.write(path, text.replace(PLACE, skip))

        val compared = Weakening(repository.root, Config.EMPTY, GitTree(repository.root, "HEAD")).issues(listOf(path))
        val scanned = Scanner(repository.root, Config.EMPTY).scan(listOf(path)).errors

        assertThat(compared.map { it.path to it.kind })
            .isEqualTo(if (found == Found.BY_NONE) emptyList() else listOf(path to "more-skipped-tests"))
        assertThat(scanned.map { it.path to it.rule })
            .isEqualTo(if (found == Found.BY_BOTH) listOf(path to "neverfail-test") else emptyList())
    }

    @Test
    fun `counts a new skip without a reason beside a skip with a reason that the scan accepts`() {
        val repository = Repository(work.resolve("repo"))
        val disabled = KOTLIN_BODY.replace("    @Test\n", "    @Disabled(\"Waits for issue 42\")\n    @Test\n")
        repository.write(KOTLIN_PATH, disabled.replace(PLACE, ""))
        repository.commit()
        repository.write(KOTLIN_PATH, disabled.replace(PLACE, "assumeTrue(ready())"))

        val compared = Weakening(repository.root, Config.EMPTY, GitTree(repository.root, "HEAD"))

        assertThat(compared.issues(listOf(KOTLIN_PATH)).map { it.path to it.kind })
            .containsExactly(KOTLIN_PATH to "more-skipped-tests")
    }

    /** Which of the comparison and the scan report a skip. */
    enum class Found { BY_NONE, BY_COMPARISON, BY_BOTH }

    private companion object {
        const val PLACE = "<skip>"
        const val JUNIT =
            "import org.junit.jupiter.api.Assertions.assertEquals\n" +
                "import org.junit.jupiter.api.Assumptions.assumeTrue\nimport org.junit.jupiter.api.Disabled\n" +
                "import org.junit.jupiter.api.Test\n\nclass CartTest {\n"
        const val KOTLIN_TEST =
            "$JUNIT    $PLACE\n    @Test\n    fun total() {\n        assertEquals(3, cart.total())\n    }\n}\n"
        const val KOTLIN_BODY =
            "$JUNIT    @Test\n    fun total() {\n        $PLACE\n        assertEquals(3, cart.total())\n    }\n}\n"
        const val GO =
            "package cart\n\nfunc TestTotal(t *testing.T) {\n\t$PLACE\n\tif total() != 3 {\n" +
                "\t\tt.Fatal(\"total\")\n\t}\n}\n"
        const val BATS = $$"@test \"total\" {\n    $$PLACE\n    run total\n    [ \"$status\" -eq 0 ]\n}\n"
        const val SWIFT =
            "import XCTest\n\nfinal class CartTests: XCTestCase {\n    func testTotal() throws {\n        $PLACE\n" +
                "        XCTAssertEqual(cart.total(), 3)\n    }\n}\n"
        const val VITEST =
            "import { expect, it, test } from 'vitest'\n\nit('adds', (ctx) => {\n  $PLACE\n" +
                "  expect(cart.total()).toBe(3)\n})\n"
        const val VITEST_FILE = "import { expect, it, test } from 'vitest'\n\n$PLACE\n"
        const val NODE =
            "import { test } from 'node:test'\nimport assert from 'node:assert/strict'\n\n" +
                "test('adds', (t) => {\n  $PLACE\n  assert.equal(cart.total(), 3)\n})\n"
        const val NODE_DEFAULT =
            "import test from 'node:test'\nimport assert from 'node:assert/strict'\n\n" +
                "test('adds', (t) => {\n  $PLACE\n  assert.equal(cart.total(), 3)\n})\n"
        const val NODE_FILE = "import { test } from 'node:test'\n\n$PLACE\n"
        const val PLAYWRIGHT =
            "import { expect, test } from '@playwright/test'\n\ntest('adds', async ({ page }) => {\n  $PLACE\n" +
                "  await expect(page.getByText('3')).toBeVisible()\n})\n"
        const val PYTHON = "import pytest\n\n\n$PLACE\ndef test_total():\n    assert total() == 3\n"
        const val PYTHON_BODY =
            "import pytest\n\n\ndef test_total():\n    $PLACE\n    assert total() == 3\n"
        const val PYTHON_PATH = "tests/test_cart.py"
        val LONG = "old(), ".repeat(5_000)
        const val KOTLIN_PATH = "src/test/kotlin/CartTest.kt"
        const val SWIFT_PATH = "Tests/CartTests.swift"
        const val SCRIPT_PATH = "tests/cart.test.ts"

        @JvmStatic
        fun skips(): List<Arguments> =
            listOf(
                Arguments.of(KOTLIN_PATH, KOTLIN_TEST, "@Disabled(\"Waits for issue 42\")", Found.BY_NONE),
                Arguments.of(KOTLIN_PATH, KOTLIN_TEST, "@Disabled", Found.BY_BOTH),
                Arguments.of(KOTLIN_PATH, KOTLIN_TEST, "@Disabled(\"42\")", Found.BY_BOTH),
                Arguments.of(KOTLIN_PATH, KOTLIN_TEST, "@EnabledOnOs(OS.MAC)", Found.BY_COMPARISON),
                Arguments.of(KOTLIN_PATH, KOTLIN_BODY, "assumeTrue(ready(), \"needs the store\")", Found.BY_NONE),
                Arguments.of(KOTLIN_PATH, KOTLIN_BODY, "assumeTrue(ready())", Found.BY_COMPARISON),
                Arguments.of(KOTLIN_PATH, KOTLIN_BODY, "assumeTrue(false)", Found.BY_BOTH),
                Arguments.of("cart_test.go", GO, "t.Skip(\"needs the store of issue 42\")", Found.BY_NONE),
                Arguments.of("cart_test.go", GO, "t.SkipNow()", Found.BY_BOTH),
                Arguments.of("tests/cart.bats", BATS, "skip \"no network\"", Found.BY_NONE),
                Arguments.of("tests/cart.bats", BATS, "skip", Found.BY_BOTH),
                Arguments.of(SWIFT_PATH, SWIFT, "throw XCTSkip(\"needs the calendar\")", Found.BY_NONE),
                Arguments.of(SWIFT_PATH, SWIFT, "throw XCTSkip()", Found.BY_BOTH),
                Arguments.of(SWIFT_PATH, SWIFT, "try XCTSkipIf(isSimulator, \"needs a device\")", Found.BY_NONE),
                Arguments.of(SWIFT_PATH, SWIFT, "try XCTSkipUnless(isDevice, \"needs a device\")", Found.BY_NONE),
                Arguments.of(SWIFT_PATH, SWIFT, "try XCTSkipUnless(isDevice)", Found.BY_COMPARISON),
                Arguments.of(SWIFT_PATH, SWIFT, "try XCTSkipIf(isSimulator, \" \")", Found.BY_COMPARISON),
                Arguments.of(SWIFT_PATH, SWIFT, "try XCTSkipIf(true, \"needs a device\")", Found.BY_BOTH),
                Arguments.of(PYTHON_PATH, PYTHON, "@pytest.mark.skip(reason='needs the store')", Found.BY_NONE),
                Arguments.of(PYTHON_PATH, PYTHON, "@pytest.mark.skip('needs the store')", Found.BY_NONE),
                Arguments.of(PYTHON_PATH, PYTHON, "@pytest.mark.skip", Found.BY_COMPARISON),
                Arguments.of(PYTHON_PATH, PYTHON, "@pytest.mark.skip()", Found.BY_COMPARISON),
                Arguments.of(PYTHON_PATH, PYTHON, "@pytest.mark.skipif(offline, reason='no network')", Found.BY_NONE),
                Arguments.of(PYTHON_PATH, PYTHON, "@pytest.mark.xfail(old(), reason='issue 42')", Found.BY_NONE),
                Arguments.of(PYTHON_PATH, PYTHON, "@pytest.mark.xfail(raises=ValueError)", Found.BY_COMPARISON),
                Arguments.of(PYTHON_PATH, PYTHON, "@pytest.mark.xfail", Found.BY_COMPARISON),
                Arguments.of(PYTHON_PATH, PYTHON, "@pytest.mark.xfail($LONG, reason='issue 42')", Found.BY_NONE),
                Arguments.of(PYTHON_PATH, PYTHON, "@unittest.skip", Found.BY_COMPARISON),
                Arguments.of(PYTHON_PATH, PYTHON, "@unittest.skip('needs the store')", Found.BY_NONE),
                Arguments.of(PYTHON_PATH, PYTHON, "@unittest.expectedFailure", Found.BY_COMPARISON),
                Arguments.of(PYTHON_PATH, PYTHON_BODY, "pytest.skip(REASON)", Found.BY_NONE),
                Arguments.of(PYTHON_PATH, PYTHON_BODY, "pytest.skip()", Found.BY_COMPARISON),
                Arguments.of(PYTHON_PATH, PYTHON_BODY, "pytest.skip(allow_module_level=True)", Found.BY_COMPARISON),
                Arguments.of(PYTHON_PATH, PYTHON_BODY, "pytest.xfail('issue 42')", Found.BY_NONE),
                Arguments.of(PYTHON_PATH, PYTHON_BODY, "pytest.xfail()", Found.BY_COMPARISON),
                Arguments.of(PYTHON_PATH, PYTHON_BODY, "self.skipTest('needs the store')", Found.BY_NONE),
                Arguments.of(SCRIPT_PATH, VITEST, "ctx.skip('needs a network')", Found.BY_NONE),
                Arguments.of(SCRIPT_PATH, VITEST, "ctx.skip(offline)", Found.BY_COMPARISON),
                Arguments.of(SCRIPT_PATH, VITEST, "ctx.skip()", Found.BY_BOTH),
                Arguments.of(SCRIPT_PATH, VITEST, "ctx.skip(' ')", Found.BY_BOTH),
                Arguments.of(SCRIPT_PATH, VITEST_FILE, "test.skip(offline, 'needs a network')", Found.BY_NONE),
                Arguments.of(SCRIPT_PATH, VITEST_FILE, "it.skipIf(offline)('adds', () => {})", Found.BY_COMPARISON),
                Arguments.of(SCRIPT_PATH, VITEST_FILE, "it.skip('adds', () => {})", Found.BY_BOTH),
                Arguments.of(SCRIPT_PATH, NODE, "t.skip('needs a network')", Found.BY_NONE),
                Arguments.of(SCRIPT_PATH, NODE, "t.todo('adds')", Found.BY_COMPARISON),
                Arguments.of(SCRIPT_PATH, NODE, "t.skip()", Found.BY_BOTH),
                Arguments.of(SCRIPT_PATH, NODE_DEFAULT, "t.skip('needs a network')", Found.BY_NONE),
                Arguments.of(SCRIPT_PATH, NODE_DEFAULT, "t.skip()", Found.BY_BOTH),
                Arguments.of(SCRIPT_PATH, NODE_FILE, "test('b', { todo: 'waits for x' }, () => {})", Found.BY_NONE),
                Arguments.of(SCRIPT_PATH, NODE_FILE, "test('b', { skip: 'macOS only' }, () => {})", Found.BY_NONE),
                Arguments.of(SCRIPT_PATH, NODE_FILE, $$"test('b', { skip: `on ${os}` }, () => {})", Found.BY_NONE),
                Arguments.of(SCRIPT_PATH, NODE_FILE, "test('b', { skip: ' ' }, () => {})", Found.BY_COMPARISON),
                Arguments.of(SCRIPT_PATH, NODE_FILE, "test('b', { skip: true }, () => {})", Found.BY_BOTH),
                Arguments.of(SCRIPT_PATH, PLAYWRIGHT, "test.skip(mobile, 'needs a mouse')", Found.BY_COMPARISON)
            )
    }
}

package de.seuhd.codeslop.cli.tests.detectors.typescript

import de.seuhd.codeslop.cli.catalog.Profile
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.tests.Baseline
import de.seuhd.codeslop.cli.tests.Scanner
import de.seuhd.codeslop.cli.tests.detectors.Detection
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

/** The node:test forms and the test fakes that the detectors find, each next to a form that passes. */
class NodeReviewTest {
    @TempDir
    lateinit var root: Path

    private val header = "import test from 'node:test'\nimport assert from 'node:assert/strict'\n"

    @Test
    fun `finds a skip or a todo that is always on, and none with a condition or a reason`() {
        val text =
            header +
                """
                test('a', { skip: true }, () => {})
                test('b', { skip: !false, timeout: 5 }, () => {})
                test('c', { todo: true
                }, () => {})
                test('d', { skip: process.platform !== 'darwin' }, () => {})
                test('e', { skip: !mac }, () => {})
                test('f', { todo: total < 3 }, () => {})
                test('g', { skip: process.platform !== 'darwin' && 'plutil exists only on macOS' }, () => {})
                test('h', { skip: 'plutil exists only on macOS' }, () => {})
                test('i', { skip: mac ? false : 'only on macOS' }, () => {})
                test('j', { skip: true && 'plutil exists only on macOS' }, () => {})
                test('k', { skip: false }, () => {})
                """.trimIndent()

        assertThat(Detection(root).lines(NodeTestSkippedTest(), "a.test.ts", text)).containsExactly(3, 4, 5)
    }

    @Test
    fun `finds an expected property that reads the same property of the actual value`() {
        val text =
            header +
                """
                assert.deepEqual(hello.session, { host: (hello.session as { host: string }).host, cwd: '/tmp' })
                assert.deepEqual(hello.session, { host: hello.session.host })
                assert.deepEqual(hello.session, { host: hello.session.name })
                assert.deepEqual(hello.session, { host: (other as { host: string }).host })
                assert.deepEqual(hello.session, { host: 'mac' })
                """.trimIndent()

        assertThat(Detection(root).lines(NodeTestTrivialAssertion(), "a.test.ts", text)).containsExactly(3, 4)
    }

    @Test
    fun `finds a double cast whose type declares the member that the call after it names`() {
        val text =
            """
            await (runtime as unknown as { control(c: string): Promise<void> }).control('status')
            await (runtime as unknown as { state: string }).state
            await (runtime as unknown as { control(): void }).handle()
            await (runtime as Runtime).control('status')
            await (runtime as unknown as { stop: () => void }).stop()
            """.trimIndent()

        assertThat(Detection(root).lines(NodeCastIntoInternals(), "a.test.ts", text)).containsExactly(1, 5)
    }

    @Test
    fun `finds a limit that a test imports from production code, and no constant of a support or missing file`() {
        val config = Config(mapOf("rules" to mapOf(RULE to mapOf("prefixes" to listOf("WATCH")))))
        val text =
            """
            import { MAX_FIELD_BYTES, WATCH_FOR_MS, NAME } from '../src/build.ts'
            import { MAX_CASES } from './cases.ts'
            import { MAX_ROWS } from '../src/gone.ts'
            assert.equal(size(payload), MAX_FIELD_BYTES)
            assert.equal(slept(), WATCH_FOR_MS)
            assert.equal(name(), NAME)
            assert.equal(cases().length, MAX_CASES)
            assert.equal(rows().length, MAX_ROWS)
            """.trimIndent()
        val production = mapOf("src/build.ts" to "export const MAX_FIELD_BYTES = 65536\n", "test/cases.ts" to "")

        assertThat(Detection(root, config).lines(NodeBoundaryConstant(), "test/a.test.ts", text, production))
            .containsExactly(4, 5)
    }

    @Test
    fun `finds a discarded parameter of a fake of a production interface, and not one of a library interface`() {
        val text =
            """
            import type { Host } from '../src/host.ts'
            import type { Server } from 'node:http'
            class FakeHost implements Host {
              compact = (_instructions: string, done: () => void) => { this.compactions.push(done) }
              send(_ : string) {}
            }
            class FakeServer implements Server {
              handle(_req: Request) {}
            }
            """.trimIndent()
        val production = mapOf("src/host.ts" to "export interface Host {}\n")

        assertThat(Detection(root).lines(NodeFakeDiscards(), "test/a.test.ts", text, production)).containsExactly(4)
    }

    @Test
    fun `scans a support file that a test imports with the detectors of support files only`() {
        write("test/launcher.test.ts", "import { FakeTmux } from './fake-tmux.ts'\ntest('a', () => {})\n")
        write("test/fake-tmux.ts", "const now = Date.now()\nconst [command, ...rest] = args.slice(4)\n")
        write("test/unused.ts", "const [command] = args.slice(4)\n")
        write("src/tmux.ts", "export const a = args.slice(4)\n")
        val files = listOf("test/launcher.test.ts", "test/fake-tmux.ts", "test/unused.ts", "src/tmux.ts")
        val scanner = Scanner(root, Config.EMPTY, profiles = Profile.bundled, files = files)

        val result = scanner.scan(null, Baseline(emptyMap()))

        assertThat((result.errors + result.candidates).map { "${it.path}:${it.line} ${it.rule}" })
            .containsExactly("test/fake-tmux.ts:2 fragile-test")
    }

    @Test
    fun `takes a constant only as a name of its own that a test imports by a relative path from production code`() {
        val text =
            """
            import { MAX_FIELD_BYTES } from '../src/build.ts'
            import { MAX_ROWS } from 'src/build.ts'
            const MAX_LOCAL = 3
            assert.equal(limits.MAX_FIELD_BYTES, 1)
            assert.equal(MAX_FIELD_BYTES.valueOf(), size(MAX_ROWS, MAX_LOCAL))
            """.trimIndent()
        val production = mapOf("src/build.ts" to "export const MAX_FIELD_BYTES = 65536\n")
        val library = mapOf("src/build.ts" to "export const MAX_ROWS = 10\n")

        val issues = Detection(root).issues(NodeBoundaryConstant(), "test/a.test.ts", text, production)
        val top =
            listOf("./src/build.ts", "src/build.ts").map { module ->
                val compared = "import { MAX_ROWS } from '$module'\nassert.equal(size(), MAX_ROWS)\n"
                Detection(root).lines(NodeBoundaryConstant(), "a.test.ts", compared, library)
            }

        assertThat(issues.map { it.line }).containsExactly(5)
        assertThat(issues.single().message).contains("MAX_FIELD_BYTES")
        assertThat(top).containsExactly(listOf(2), emptyList())
    }

    @Test
    fun `reads a fake in a support file, the parameter after a comma, and no call named implements`() {
        val text =
            """
            import type { Host } from '../src/host.ts'
            checker.implements({ send(_text: string) {} })
            function f(_a: string) {}
            class FakeHost implements Host {
              send(text: string, _done: () => void) {}
            }
            """.trimIndent()
        val production = mapOf("src/host.ts" to "export interface Host {}\n")

        assertThat(Detection(root).lines(NodeFakeDiscards(), "test/a.test.ts", text, production)).containsExactly(5)
        write("test/b.test.ts", "import { FakeHost } from './fake-host.ts'\ntest('b', () => {})\n")
        write(
            "test/fake-host.ts",
            "import type { Host } from '../src/host.ts'\nclass FakeHost implements Host { send(_a: string) {} }\n"
        )
        write("src/host.ts", "export interface Host {}\n")
        val files = listOf("test/b.test.ts", "test/fake-host.ts", "src/host.ts")
        val result =
            Scanner(
                root,
                Config.EMPTY,
                profiles = Profile.bundled,
                files = files
            ).scan(null, Baseline(emptyMap()))
        assertThat(result.candidates.map { "${it.path}:${it.line} ${it.rule}" })
            .containsExactly("test/fake-host.ts:2 neverfail-test")
    }

    private fun write(
        path: String,
        text: String
    ) {
        Files.createDirectories(root.resolve(path).parent)
        Files.writeString(root.resolve(path), text)
    }

    private companion object {
        const val RULE = "neverfail-test"
    }
}

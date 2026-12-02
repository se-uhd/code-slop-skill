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

/** The forms of node:test and of the fakes of its tests that the review of pi-mattermost found. */
class NodeReviewTest {
    @TempDir
    lateinit var root: Path

    private val header = "import test from 'node:test'\nimport assert from 'node:assert/strict'\n"

    @Test
    fun `finds a skip whose value is true, a comparison, or a negation, and no skip with a reason`() {
        val text =
            header +
                """
                test('a', { skip: process.platform !== 'darwin' }, () => {})
                test('b', { skip: !mac }, () => {})
                test('c', { todo: true }, () => {})
                test('d', { skip: process.platform !== 'darwin' && 'plutil exists only on macOS' }, () => {})
                test('e', { skip: 'plutil exists only on macOS' }, () => {})
                test('f', { skip: mac ? false : 'only on macOS' }, () => {})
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
            """.trimIndent()

        assertThat(Detection(root).lines(NodeCastIntoInternals(), "a.test.ts", text)).containsExactly(1)
    }

    @Test
    fun `finds a limit that a test imports by name from production code, and no constant of a helper`() {
        val config = Config(mapOf("tests" to mapOf("rules" to mapOf(RULE to mapOf("prefixes" to listOf("WATCH"))))))
        val text =
            """
            import { MAX_FIELD_BYTES, WATCH_FOR_MS, NAME } from '../src/build.ts'
            import { MAX_CASES } from './cases.ts'
            assert.equal(size(payload), MAX_FIELD_BYTES)
            assert.equal(slept(), WATCH_FOR_MS)
            assert.equal(name(), NAME)
            assert.equal(cases().length, MAX_CASES)
            """.trimIndent()
        val production = mapOf("src/build.ts" to "export const MAX_FIELD_BYTES = 65536\n", "test/cases.ts" to "")

        assertThat(Detection(root, config).lines(NodeConstraintConstant(), "test/a.test.ts", text, production))
            .containsExactly(3, 4)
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
    fun `scans a helper that a test imports with the detectors of helpers only`() {
        write("test/launcher.test.ts", "import { FakeTmux } from './fake-tmux.ts'\ntest('a', () => {})\n")
        write("test/fake-tmux.ts", "const now = Date.now()\nconst [command, ...rest] = args.slice(4)\n")
        write("test/unused.ts", "const [command] = args.slice(4)\n")
        write("src/tmux.ts", "export const a = args.slice(4)\n")
        val files = listOf("test/launcher.test.ts", "test/fake-tmux.ts", "test/unused.ts", "src/tmux.ts")
        val scanner = Scanner(root, Config.EMPTY, profiles = Profile.bundled, files = files)

        val result = scanner.scan(null, Baseline(emptyMap()))

        assertThat((result.errors + result.candidates).map { "${it.path}:${it.line} ${it.rule}" })
            .containsExactly("test/fake-tmux.ts:2 double-reads-arguments-by-position")
    }

    private fun write(
        path: String,
        text: String
    ) {
        Files.createDirectories(root.resolve(path).parent)
        Files.writeString(root.resolve(path), text)
    }

    private companion object {
        const val RULE = "boundary-from-production-constant"
    }
}

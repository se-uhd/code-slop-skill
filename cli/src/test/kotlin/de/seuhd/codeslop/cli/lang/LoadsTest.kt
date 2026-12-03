package de.seuhd.codeslop.cli.lang

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/** The files whose functions a file can call, as each language adapter names them, matched against a few paths. */
class LoadsTest {
    private fun loaded(
        path: String,
        text: String,
        paths: List<String>
    ): List<String> {
        val file = SourceFile(path, Languages.of(path) { text }!!, text)
        val patterns = file.language.loads(file)
        return paths.filter { candidate -> patterns.any { it.matches(candidate) } }
    }

    @Test
    fun `resolves a relative path within the root and leaves out one that leads out of it`() {
        assertThat(LoadPaths.resolve("tests/unit", "../helpers/./common.bash")).isEqualTo("tests/helpers/common.bash")
        assertThat(LoadPaths.resolve("", "helper.bash")).isEqualTo("helper.bash")
        assertThat(LoadPaths.resolve("tests", "../../outside.bash")).isNull()
        assertThat(LoadPaths.directory("helper.bash")).isEmpty()
    }

    @Test
    fun `loads the files of load, source, a dot, and bats_load_library in bats`() {
        val text =
            $$"""
            setup() {
                load helper
                load "${BATS_TEST_DIRNAME}/../lib/stubs"
                source "$BATS_TEST_DIRNAME/fixtures.bash"
                . tests/env.sh
                source "$REPO_DIR/lib/common.sh"
                bats_load_library bats-assert
                source "$(dirname "$0")/dynamic.bash"
                source /etc/profile
                load ../../outside
            }
            """.trimIndent()
        val paths =
            listOf(
                "tests/helper.bash",
                "tests/helper",
                "lib/stubs.bash",
                "tests/fixtures.bash",
                "tests/env.sh",
                "lib/common.sh",
                "vendor/bats-assert/load.bash",
                "tests/dynamic.bash",
                "tests/other.bash",
                "helper.bash"
            )

        assertThat(loaded("tests/deploy.bats", text, paths)).containsExactly(
            "tests/helper.bash",
            "tests/helper",
            "lib/stubs.bash",
            "tests/fixtures.bash",
            "tests/env.sh",
            "lib/common.sh",
            "vendor/bats-assert/load.bash",
            "tests/dynamic.bash"
        )
    }

    @Test
    fun `loads the path of source in any directory, with an expansion as any name`() {
        val paths = listOf("mac/agent.sh", "tests/mac/agent.sh", "lib/common.sh", "mac/sub/x.sh")

        assertThat(loaded("tests/a.bats", $$"source \"$ROOT/mac/$1\"\n", paths))
            .containsExactly("mac/agent.sh", "tests/mac/agent.sh")
        assertThat(loaded("tests/a.bats", $$"source \"$1\"\n", paths)).containsExactlyElementsOf(paths)
        assertThat(loaded("tests/a.bats", "source ../../lib/common.sh\n", paths)).containsExactly("lib/common.sh")
    }

    @Test
    fun `loads the modules that a test of TypeScript imports by a relative path`() {
        val text = "import { fake } from './fake.js'\nimport { run } from '../support'\nimport x from 'vitest'\n"
        val paths = listOf("test/fake.ts", "support/index.ts", "test/other.ts", "vitest.ts")

        assertThat(loaded("test/a.test.ts", text, paths)).containsExactly("test/fake.ts", "support/index.ts")
    }

    @Test
    fun `loads nothing in a language whose code names a package or a type instead of a file`() {
        assertThat(loaded("pkg/a_test.go", "package pkg\n", listOf("pkg/helpers_test.go"))).isEmpty()
        assertThat(loaded("src/test/kotlin/a/CartTest.kt", "import a.b.check\n", listOf("src/test/kotlin/a/b/C.kt")))
            .isEmpty()
        assertThat(loaded("test_cart.py", "from .helpers import check\n", listOf("helpers.py"))).isEmpty()
    }
}

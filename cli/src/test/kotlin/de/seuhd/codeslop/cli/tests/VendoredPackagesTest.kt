package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.config.Config
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/** `scan-tests` skips the packages of Python that a project vendors or installs, as it skips `node_modules`. */
class VendoredPackagesTest {
    @TempDir
    lateinit var root: Path

    private val files by lazy { TestFiles(root, Config.EMPTY) }

    @Test
    fun `skips the tests and the sources of vendored and installed packages of Python`() {
        val paths =
            listOf(
                "skills/report/scripts/_vendor/toolz/tests/test_functoolz.py",
                ".venv/lib/python3.12/site-packages/pkg/tests/test_pkg.py",
                "tools/.venv/lib/test_tool.py",
                "lib/python3.12/site-packages/pkg/test_pkg.py",
                "venv/lib/test_env.py",
                ".tox/py312/lib/test_env.py",
                ".nox/tests/test_env.py",
                "__pypackages__/3.12/lib/pkg/test_pkg.py",
                "tests/test_shop.py",
                "src/venv/test_env.py"
            )

        assertThat(paths.map(files::isTest))
            .containsExactly(false, false, false, false, false, false, false, false, true, true)
        assertThat(files.isProduction("src/shop/_vendor/toolz/functoolz.py")).isFalse()
        assertThat(files.isProduction("src/shop/orders.py")).isTrue()
    }
}

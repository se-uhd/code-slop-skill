package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.tests.Weakening
import de.seuhd.codeslop.cli.util.GitTree
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Path

/** `workaround` counts the assertions of pytest, unittest, and the libraries whose assertions start with `assert`. */
class PythonLossesTest {
    @TempDir
    lateinit var work: Path

    private fun lost(line: String): List<Pair<String, String>> {
        val repository = Repository(work.resolve("repo"))
        val kept = "def test_total(self):\n    assert total() == 3\n"
        repository.write(PATH, "$kept    $line\n")
        repository.commit()
        repository.write(PATH, kept)
        return Weakening(repository.root, Config.EMPTY, GitTree(repository.root, "HEAD"))
            .issues(listOf(PATH))
            .map { it.path to it.kind }
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "assert count() == 1",
            "if ready: assert(count() == 1)",
            "self.assertEqual(count(), 1)",
            "self.fail('no order')",
            "with pytest.raises(ValueError): order(-1)",
            "with raises(ValueError): order(-1)",
            "with pytest.warns(UserWarning): order(0)",
            "pytest.fail('no order')",
            "store.save.assert_called_once_with(3)",
            "np.testing.assert_allclose(total(), 3.0)"
        ]
    )
    fun `counts a removed assertion`(line: String) {
        assertThat(lost(line)).containsExactly(PATH to "fewer-assertions")
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "# assert count() == 1",
            "text = 'assert count() == 1'",
            "def assert_total(value): return value",
            "errors.raises(3)"
        ]
    )
    fun `does not count a comment, a string, the head of a helper, or another call`(line: String) {
        assertThat(lost(line)).isEmpty()
    }

    private companion object {
        const val PATH = "tests/test_cart.py"
    }
}

package de.seuhd.codeslop.cli.catalog

import de.seuhd.codeslop.cli.Cli
import de.seuhd.codeslop.cli.Terminal
import de.seuhd.codeslop.cli.check.CheckResult
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path

/** `catalog --check` rejects a general rule that names a repository listed in `[catalog] repositories`. */
class CatalogRepositoriesTest {
    @TempDir
    lateinit var work: Path

    private val err = ByteArrayOutputStream()

    private fun run(vararg args: String): Int {
        val terminal =
            Terminal(PrintStream(ByteArrayOutputStream()), PrintStream(err), work, ByteArrayInputStream(ByteArray(0)))
        return Cli(terminal).run(args.toList())
    }

    @Test
    fun `refuses the name of a repository in a field of a rule and accepts it in its references`() {
        Files.createDirectories(work.resolve("plugins/code-slop/rules"))
        Files.writeString(
            work.resolve("plugins/code-slop/rules/tests.toml"),
            "[[rule]]\nid = \"asserts-only-own-setup\"\ntitle = \"One\"\ndetection = \"judgment\"\n" +
                "rationale = \"A review of the Shop App found two tests.\"\n" +
                "references = [\"shop-app, docs/review.md\"]\n"
        )
        Files.writeString(work.resolve("code-slop.toml"), "[catalog]\nrepositories = [\"shop-app\"]\n")

        run("catalog", "--write-docs", "--root", work.toString())
        val check = run("catalog", "--check", "--root", work.toString())

        assertThat(check).isEqualTo(CheckResult.EXIT_VIOLATIONS)
        assertThat(err.toString().lines().filter { "shop-app" in it })
            .containsExactly("rules/tests.toml: asserts-only-own-setup: the rationale names shop-app")
    }
}

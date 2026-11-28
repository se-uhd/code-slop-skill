package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import de.seuhd.codeslop.cli.support.Repository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/** The comparison of the configuration of the working tree with that of a base revision (A2). */
class LooseningTest {
    @TempDir
    lateinit var work: Path

    private fun config(text: String): Config = Config(Toml.parse(text))

    private fun changes(
        base: String,
        current: String
    ): List<String> = Loosening(config(base), config(current)).changes()

    @Test
    fun `finds each loosening of the files that the scan reads`() {
        val base = "[tests]\ninclude = [\"checks/*.kt\", \"tools/*.kt\"]\nexclude = [\"models/**\"]\n"
        val current =
            "[tests]\ninclude = [\"tools/*.kt\"]\n" +
                "exclude = [{ path = \"models/**\", reason = \"the models by design\" }, \"gen/**\"]\n"

        assertThat(changes(base, current))
            .containsExactly("adds gen/** to [tests] exclude", "drops checks/*.kt from [tests] include")
    }

    @Test
    fun `finds each loosening of a rule and none of a rule that the base turned off`() {
        val base =
            "[tests.rules.T2b]\nprefixes = [\"MAX_\", \"MIN_\", \"LIMIT_\"]\n" +
                "[tests.rules.I1]\nexclude = [\"a/**\"]\n[tests.rules.I3]\nenabled = false\n"
        val current =
            "[tests.rules.T2b]\nprefixes = [\"MAX_\"]\n" +
                "[tests.rules.I1]\nexclude = [\"a/**\", \"b/**\"]\nmin-words = 4\n" +
                "[tests.rules.I3]\nexclude = [\"c/**\"]\n[tests.rules.N5]\nenabled = false\n" +
                "[tests.rules.I1b]\nmin-words = 5\n"

        assertThat(changes(base, current))
            .containsExactly(
                "adds b/** to [tests.rules.I1] exclude",
                "raises [tests.rules.I1] min-words from 3 to 4",
                "turns off N5",
                "drops MIN_ from [tests.rules.T2b] prefixes",
                "drops LIMIT_ from [tests.rules.T2b] prefixes"
            )
    }

    @Test
    fun `finds the defaults of T2b and of min-words dropped or raised by a configuration`() {
        val current = "[tests.rules.T2b]\nprefixes = [\"MIN_\", \"LIMIT_\"]\n[tests.rules.I1b]\nmin-words = 6\n"

        val other = "[tests.rules.N5]\nmin-words = 2\nprefixes = [\"A_\"]\n"

        assertThat(changes("", current))
            .containsExactly(
                "raises [tests.rules.I1b] min-words from 5 to 6",
                "drops MAX_ from [tests.rules.T2b] prefixes"
            )
        assertThat(changes(other, "[tests.rules.N5]\nmin-words = 9\n")).isEmpty()
    }

    @Test
    fun `finds the heuristic rules reported, the exemption form loosened, and the hooks turned off`() {
        val base = "[exemptions]\nafter = ['ADR-\\d{3} ']\n[hook]\nstop = true\n"
        val current = "[tests]\nheuristics = \"report\"\n[hook]\ntests = false\nstop = false\n"

        assertThat(changes(base, current))
            .containsExactly(
                "sets [tests] heuristics = \"report\", so the heuristic rules no longer fail",
                "removes [exemptions] after, so a plain exemption comment counts",
                "turns off the hook with [hook] tests = false",
                "turns off the hook with [hook] stop = false"
            )
        assertThat(changes("[exemptions]\nafter = ['ADR-\\d{3} ']\n", "[exemptions]\nafter = ['ADR-\\d{3} ', '.*']\n"))
            .containsExactly("adds '.*' to [exemptions] after")
        assertThat(changes("", "[exemptions]\nafter = ['(ADR-\\d{3} )?', 'ADR-\\d{3} ', '[']\n"))
            .containsExactly("adds '(ADR-\\d{3} )?' to [exemptions] after", "adds '[' to [exemptions] after")
        assertThat(changes("[tests]\nheuristics = \"report\"\n", "[tests]\nheuristics = \"report\"\n")).isEmpty()
    }

    @Test
    fun `finds an old Bash replaced by a new one or removed, and passes a new Bash that becomes old`() {
        val old = "[tests.bats]\nbash = \"3.2.57\"\n"

        assertThat(changes(old, "[tests.bats]\nbash = \"5.2\"\n")).singleElement().asString().contains("bash to 5.2")
        assertThat(changes(old, "")).singleElement().asString().contains("removes [tests.bats] bash")
        assertThat(changes(old, "[tests.bats]\nbash = \"4.0\"\n")).isEmpty()
        assertThat(changes("[tests.bats]\nbash = \"4.1\"\n", old)).isEmpty()
        assertThat(changes("[tests.bats]\nbash = \"4\"\n", "")).singleElement()
    }

    @Test
    fun `passes a configuration that checks as much or more`() {
        val base = "[tests]\nexclude = [\"models/**\"]\n[tests.rules.I5]\nexclude = [\"a/**\"]\n"
        val current =
            "[tests]\ninclude = [\"tools/*.kt\"]\n" +
                "exclude = [{ path = \"models/**\", reason = \"the models by design\" }]\n" +
                "[tests.rules.I5]\nexclude = []\n[tests.rules.T2b]\nprefixes = [\"MAX_\", \"MIN_\", \"LIMIT_\"]\n" +
                "[exemptions]\nafter = []\n"

        assertThat(changes(base, current)).isEmpty()
    }

    @Test
    fun `compares the working tree with each configuration file of the commit, and with the defaults without one`() {
        val repository = Repository(work.resolve("repo"))
        val kept = ".claude/code-slop/code-slop.toml"
        repository.write("code-slop.toml", "[tests.rules.N5]\nenabled = false\nreason = \"the old tests\"\n")
        repository.write(kept, "[exemptions]\nafter = ['ADR-\\d{3} ']\n")
        repository.commit()
        val head = repository.git("rev-parse", "HEAD")
        repository.git("rm", "-q", "code-slop.toml")
        val strict = Loosening.violations(repository.root, head, "HEAD")
        repository.write(kept, "[exemptions]\nafter = ['ADR-\\d{3} ']\n[hook]\ntests = false\n")

        val violations = Loosening.violations(repository.root, head, "HEAD")
        val fresh = Loosening.violations(repository.root, null, "the start")

        assertThat(strict).isEmpty()
        assertThat(violations + fresh).hasSize(2).allSatisfy {
            assertThat(it.path).isEqualTo(kept)
            assertThat(it.message).startsWith("[A2] Against ").contains("[hook] tests = false")
        }
        assertThat(fresh.single().message).contains("the start")
    }
}

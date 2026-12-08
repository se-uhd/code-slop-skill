package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.ConfigException
import de.seuhd.codeslop.cli.config.Toml
import de.seuhd.codeslop.cli.support.Repository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/** The comparison of the configuration of the working tree with that of a base revision (`change-weakens-test`). */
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
    fun `finds a glob dropped from the data files, and none added`() {
        val base = "[tests]\ndata = [\"mac/*.tsv\", \"docs/*.json\"]\n"
        val current = "[tests]\ndata = [\"docs/*.json\", \"data/*.csv\"]\n"

        assertThat(changes(base, current)).singleElement().asString().contains("mac/*.tsv", "[tests] data")
        assertThat(changes(current, "$current\n")).isEmpty()
    }

    @Test
    fun `finds each loosening of a rule and none of a rule that the base turned off`() {
        val base =
            "[tests.rules.boundary-from-production-constant]\nprefixes = [\"MAX_\", \"MIN_\", \"LIMIT_\"]\n" +
                "[tests.rules.repeats-production-text]\nexclude = [\"a/**\"]\n[tests.rules.reaches-into-internals]\n" +
                "enabled = false\n"
        val current =
            "[tests.rules.boundary-from-production-constant]\nprefixes = [\"MAX_\"]\n" +
                "[tests.rules.repeats-production-text]\nexclude = [\"a/**\", \"b/**\"]\nmin-words = 4\n" +
                "[tests.rules.reaches-into-internals]\nexclude = [\"c/**\"]\n[tests.rules.skip-without-reason]\n" +
                "enabled = false\n" +
                "[tests.rules.compares-incidental-prose]\nmin-words = 5\n"

        assertThat(changes(base, current))
            .containsExactly(
                "drops MIN_ from [tests.rules.boundary-from-production-constant] prefixes",
                "drops LIMIT_ from [tests.rules.boundary-from-production-constant] prefixes",
                "adds b/** to [tests.rules.repeats-production-text] exclude",
                "raises [tests.rules.repeats-production-text] min-words from 3 to 4",
                "turns off skip-without-reason"
            )
    }

    @Test
    fun `finds a raised default of min-words, and no loosening by added prefixes of a boundary constant`() {
        val current =
            "[tests.rules.boundary-from-production-constant]\nprefixes = [\"MIN_\", \"LIMIT_\"]\n" +
                "[tests.rules.compares-incidental-prose]\nmin-words = 6\n"

        val other = "[tests.rules.skip-without-reason]\nmin-words = 2\nprefixes = [\"A_\"]\n"

        assertThat(
            changes("", current)
        ).containsExactly("raises [tests.rules.compares-incidental-prose] min-words from 5 to 6")
        assertThat(changes(other, "[tests.rules.skip-without-reason]\nmin-words = 9\n")).isEmpty()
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
    fun `finds a glob of an old Bash that is removed or set to a new one, unless the Bash of the files stays old`() {
        val old = "[tests.bats.bash-files]\n\"tests/mac-*.bats\" = \"3.2\"\n"
        val newer = "[tests.bats.bash-files]\n\"tests/mac-*.bats\" = \"5.2\"\n"

        assertThat(changes(old, "")).singleElement().asString().contains("removes [tests.bats.bash-files]")
        assertThat(changes(old, newer)).singleElement().asString().contains("mac-*.bats\" to 5.2")
        assertThat(changes(old, "[tests.bats]\nbash = \"3.2\"\n")).isEmpty()
        assertThat(changes(old, "[tests.bats.bash-files]\n\"tests/mac-*.bats\" = \"4.0\"\n")).isEmpty()
        assertThat(changes(newer, "")).isEmpty()
    }

    @Test
    fun `finds each search that tests searches adds`() {
        val base = "[tests.searches]\ncalls = [\"postsOf\"]\npresent = [\"seen\"]\nreason = \"the e2e helpers\"\n"
        val current =
            "[tests.searches]\ncalls = [\"postsOf\", \"withText\"]\npresent = [\"seen\", \"toBeVisible\"]\n" +
                "reason = \"the e2e helpers\"\n"

        assertThat(changes(base, current))
            .containsExactly("adds withText to [tests.searches] calls", "adds toBeVisible to [tests.searches] present")
        assertThat(changes(current, base)).isEmpty()
    }

    @Test
    fun `finds each convention that the repository no longer follows`() {
        val base = "[tests]\nconventions = [\"controller-test-mocks-services\", \"other-convention\"]\n"
        val current = "[tests]\nconventions = [\"other-convention\"]\n"

        assertThat(
            changes(base, current)
        ).containsExactly("drops controller-test-mocks-services from [tests] conventions")
        assertThat(changes(current, base)).isEmpty()
    }

    @Test
    fun `passes a configuration that checks as much or more`() {
        val base = "[tests]\nexclude = [\"models/**\"]\n[tests.rules.fixed-sleep]\nexclude = [\"a/**\"]\n"
        val current =
            "[tests]\ninclude = [\"tools/*.kt\"]\n" +
                "exclude = [{ path = \"models/**\", reason = \"the models by design\" }]\n" +
                "[tests.rules.fixed-sleep]\nexclude = []\n[tests.rules.boundary-from-production-constant]\n" +
                "prefixes = [\"MAX_\", \"MIN_\", \"LIMIT_\"]\n" +
                "[exemptions]\nafter = []\n"

        assertThat(changes(base, current)).isEmpty()
    }

    @Test
    fun `reads a value of the wrong type in the base as absent, and refuses one in the working tree`() {
        val sleep = "[tests.rules.fixed-sleep]\nenabled = "

        assertThat(changes("$sleep\"false\"\n", "${sleep}false\n")).containsExactly("turns off fixed-sleep")
        assertThat(changes("[hook]\ntests = \"false\"\n", "[hook]\ntests = false\n"))
            .containsExactly("turns off the hook with [hook] tests = false")
        assertThatThrownBy { changes("", "$sleep\"no\"\n") }
            .isInstanceOf(ConfigException::class.java)
            .hasMessageStartingWith("[tests.rules.fixed-sleep] enabled ")
    }

    @Test
    fun `compares with a commit whose configuration holds a value of the wrong type`() {
        val repository = Repository(work.resolve("repo"))
        repository.write("code-slop.toml", "[tests.rules.fixed-sleep]\nenabled = \"false\"\n")
        repository.commit()
        val head = repository.git("rev-parse", "HEAD")
        repository.write("code-slop.toml", "[tests.rules.fixed-sleep]\nenabled = false\n")

        val violations = Loosening.violations(repository.root, head, "HEAD")

        assertThat(violations).singleElement().satisfies({
            assertThat(it.path).isEqualTo("code-slop.toml")
            assertThat(it.message).startsWith("[change-weakens-test] Against ").contains("turns off fixed-sleep")
        })
    }

    @Test
    fun `compares the working tree with each configuration file of the commit, and with the defaults without one`() {
        val repository = Repository(work.resolve("repo"))
        val kept = ".claude/code-slop/code-slop.toml"
        repository.write(
            "code-slop.toml",
            "[tests.rules.skip-without-reason]\nenabled = false\nreason = \"the old tests\"\n"
        )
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
            assertThat(it.message).startsWith("[change-weakens-test] Against ").contains("[hook] tests = false")
        }
        assertThat(fresh.single().message).contains("the start")
    }
}
